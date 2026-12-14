package com.example.everme.conf;

import com.example.everme.common.JsonUtils;

import org.springframework.jdbc.core.ConnectionCallback;

import java.util.HashMap;

import java.util.Map;

import org.apache.ibatis.mapping.BoundSql;

import org.apache.ibatis.mapping.MappedStatement;

import java.sql.ResultSet;

import java.sql.PreparedStatement;

import java.io.InputStream;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.everme.conversation.dao.ConversationSearchDao;
import com.example.everme.conversation.service.ConversationKnowledgeService;
import com.example.everme.conversation.service.SessionService;
import com.example.everme.conversation.service.ViewerConversationService;
import com.example.everme.conversation.service.OwnerConversationService;
import com.example.everme.conversation.support.ViewerAnswerControl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class KnowledgeConfiguration {
    // knowledge.command가 있으면 지정한 관리 명령을 실행하고 서버를 종료한다. smoke는 실제 AI를 호출한다.
    @Bean
    @ConditionalOnProperty(name = "knowledge.command")
    CommandLineRunner knowledgeCommand(Environment environment, JdbcTemplate jdbc, TransactionTemplate tx,
            ConversationSearchDao dao, ConversationKnowledgeService knowledge, ViewerConversationService clones, SessionService sessions,
            OwnerConversationService owners, SqlSessionFactory factory, ObjectMapper json,
            ConfigurableApplicationContext context) {
        return args -> {
            int code = 0;
            try {
                String command = environment.getRequiredProperty("knowledge.command");
                if ("migrate".equals(command)) {
                    String sql;
                    try (InputStream input = new ClassPathResource("db/knowledge-search.sql").getInputStream()) {
                        sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                    }
                    tx.executeWithoutResult(status -> jdbc.execute(sql));
                    System.out.println("knowledge migration applied");
                } else if ("report".equals(command)) {
                    System.out.println(jdbc.queryForMap(
                            "SELECT count(*) AS raw_pairs,count(*) FILTER(WHERE m.embedding IS NULL) AS missing_vectors,count(*) FILTER(WHERE m.content='USER: '||m.user_text) AS user_only_content FROM session_messages m JOIN sessions s ON s.session_id=m.session_id WHERE s.is_active AND m.metadata->>'deleted_at' IS NULL AND COALESCE((m.metadata->>'synthetic')::boolean,false)=false"));
                    System.out.println(jdbc.queryForMap(
                            "SELECT count(*) AS archived,count(*) FILTER(WHERE m.id IS NULL) AS orphaned,count(*) FILTER(WHERE v.content IS DISTINCT FROM m.content OR v.embedding IS DISTINCT FROM m.embedding) AS different_copies FROM vector_store v LEFT JOIN session_messages m ON m.id=v.source_session_record_id"));
                    System.out.println(jdbc.queryForList(
                            "SELECT tablename,indexname FROM pg_indexes WHERE schemaname=current_schema() AND tablename IN ('session_messages','vector_store','conversation_search_documents')"));
                } else if ("backfill".equals(command)) {
                    if (!dao.selectSearchSchemaReady())
                        throw new IllegalStateException("먼저 migrate 명령을 실행해야 합니다.");
                    // 한 실행에서 실패한 대상을 무한 재시도하지 않고 다음 실행에서 이어간다.
                    List<Long> ids = dao.selectAllPendingSessions(1, Integer.MAX_VALUE);
                    int completed = 0;
                    for (Long id : ids) {
                        knowledge.indexConversation(id);
                        System.out.println(
                                "knowledge backfill session=" + id + " completed=" + (++completed) + "/" + ids.size());
                    }
                } else if ("smoke".equals(command)) {
                    // 외부 AI를 사용하는 실제 도구 경로 검증. 임시 대화·답변은 전부 롤백한다.
                    tx.executeWithoutResult(status -> {
                        status.setRollbackOnly();
                        String owner = jdbc.queryForObject(
                                "SELECT email FROM member WHERE is_active ORDER BY email LIMIT 1", String.class);
                        Long session = jdbc.queryForObject(
                                "INSERT INTO sessions(owner_email,viewer_email,conversation_type,topic) VALUES(?,?,'owner','검증기록Q7') RETURNING session_id",
                                Long.class, owner, owner);
                        jdbc.update(
                                "INSERT INTO session_messages(session_id,content,user_text,assistant_text,user_received_at,assistant_received_at,pair_no,status,access_level) VALUES(?,?,?, ?,now(),now(),1,'saved',1)",
                                session, "USER: 응\nASSISTANT: 어떤 거?", "응", "검증기록Q7의 과일 취향을 확인할게. 어떤 과일 좋아해?");
                        Long answerId = jdbc.queryForObject(
                                "INSERT INTO session_messages(session_id,content,user_text,assistant_text,user_received_at,assistant_received_at,pair_no,status,access_level) VALUES(?,?,?, ?,now(),now(),2,'saved',1) RETURNING id",
                                Long.class, session, "USER: 사과\nASSISTANT: 그렇구나", "사과", "그렇구나");
                        knowledge.indexConversation(session);
                        Map<String, Object> conversation = sessions.createViewerSession(owner, owner, session);
                        Long viewerSession = Long.valueOf(String.valueOf(conversation.get("sessionId")));
                        Map<String, Object> result = clones.generateAndSaveAnswer(owner, owner, viewerSession,
                                "검증기록Q7에서 사용자가 좋아한다고 답한 과일은 무엇인가요?", 4, ViewerAnswerControl.none());
                        if (!String.valueOf(result.get("answer")).contains("사과")
                                || !String.valueOf(result.get("evidenceIds")).contains(answerId.toString()))
                            throw new IllegalStateException("생략된 과일 답변을 실제 원문 근거로 확인하지 못했습니다.");
                        StringBuilder streamed = new StringBuilder();
                        Map<String, Object> ownerResult = owners.generateAndSaveReply(owner, null,
                                "검증기록Q7에서 내가 좋아한다고 답한 과일이 뭐였지?", List.of(), null, streamed::append, answer -> { }, () -> false);
                        if (!String.valueOf(ownerResult.get("turns")).contains("사과")
                                || !streamed.toString().contains("사과"))
                            throw new IllegalStateException("owner 검색·스트리밍 경로에서 과일 답변을 확인하지 못했습니다.");
                        System.out.println(
                                "knowledge smoke: viewer_answer=true raw_evidence=true owner_stream=true fixture_rollback=true");
                    });
                } else if ("explain".equals(command)) {
                    Map<String, Object> sample = jdbc.queryForMap(
                            "SELECT s.owner_email,m.embedding::text AS vector FROM session_messages m JOIN sessions s ON s.session_id=m.session_id WHERE s.is_active AND s.conversation_type='owner' AND m.embedding IS NOT NULL AND m.metadata->>'deleted_at' IS NULL ORDER BY m.sequence_no DESC LIMIT 1");
                    for (boolean recent : List.of(true, false)) {
                        Map<String, Object> parameters = new HashMap<>();
                        parameters.put("ownerEmail", sample.get("owner_email"));
                        parameters.put("viewerEmail", null);
                        parameters.put("sessionId", null);
                        parameters.put("maxAccessLevel", 4);
                        parameters.put("recent", recent);
                        parameters.put("queryVector", sample.get("vector"));
                        parameters.put("keywords", List.of());
                        parameters.put("offset", 0);
                        MappedStatement statement = factory.getConfiguration().getMappedStatement(
                                "com.example.everme.conversation.dao.ConversationSearchDao.selectAllSearchResults");
                        BoundSql bound = statement.getBoundSql(parameters);
                        String plan = jdbc
                                .execute((ConnectionCallback<String>) connection -> {
                                    try (PreparedStatement query = connection.prepareStatement(
                                            "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + bound.getSql())) {
                                        new DefaultParameterHandler(statement, parameters, bound).setParameters(query);
                                        try (ResultSet result = query.executeQuery()) {
                                            result.next();
                                            return result.getString(1);
                                        }
                                    }
                                });
                        Object parsed = json.readValue(plan, Object.class);
                        Map<String, Object> root = JsonUtils
                                .map(JsonUtils.list(parsed).getFirst());
                        System.out.println("knowledge explain scope=" + (recent ? "RECENT" : "ALL") + " executionMs="
                                + root.get("Execution Time"));
                        printPlan(JsonUtils.map(root.get("Plan")));
                    }
                } else if ("verify".equals(command)) {
                    System.out.println(jdbc
                            .queryForList("SELECT status,count(*) FROM conversation_search_documents GROUP BY status"));
                    System.out.println(jdbc.queryForMap(
                            "SELECT count(*) AS pending_sessions FROM sessions WHERE is_active AND (COALESCE((knowledge_state->>'dirty')::boolean,false) OR COALESCE((knowledge_state->>'version')::int,0)<>1) AND EXISTS(SELECT 1 FROM session_messages m WHERE m.session_id=sessions.session_id AND m.metadata->>'deleted_at' IS NULL AND COALESCE((m.metadata->>'synthetic')::boolean,false)=false)"));
                    System.out.println(jdbc.queryForList(
                            "SELECT session_id,knowledge_state FROM sessions WHERE is_active AND (COALESCE((knowledge_state->>'dirty')::boolean,false) OR COALESCE((knowledge_state->>'version')::int,0)<>1) AND EXISTS(SELECT 1 FROM session_messages m WHERE m.session_id=sessions.session_id AND m.metadata->>'deleted_at' IS NULL AND COALESCE((m.metadata->>'synthetic')::boolean,false)=false)"));
                    System.out.println(jdbc.queryForMap(
                            "SELECT count(*) AS eligible_raw,count(*) FILTER(WHERE m.embedding IS NULL) AS missing_vectors,count(*) FILTER(WHERE COALESCE(m.metadata->>'knowledge_raw_version','0')<>'1') AS old_raw_version FROM session_messages m JOIN sessions s ON s.session_id=m.session_id WHERE s.is_active AND m.metadata->>'deleted_at' IS NULL AND COALESCE((m.metadata->>'synthetic')::boolean,false)=false"));
                } else
                    throw new IllegalArgumentException(
                            "knowledge.command는 report, migrate, backfill, smoke, explain, verify 중 하나여야 합니다.");
            } catch (Exception failure) {
                code = 1;
                // 연결 문자열·원문·키를 CLI 출력에 싣지 않는다.
                System.err.println("knowledge command failed: " + failure.getClass().getSimpleName());
            }
            int result = code;
            System.exit(SpringApplication.exit(context, () -> result));
        };
    }

    // 실행 계획에서 노드 종류·처리 행 수·반복 횟수를 출력한다. 원문과 필터 값은 출력하지 않는다.
    private static void printPlan(Map<String, Object> plan) {
        System.out.println("plan node=" + plan.get("Node Type") + " cte=" + plan.getOrDefault("CTE Name", "") + " rows="
                + plan.get("Actual Rows") + " loops=" + plan.get("Actual Loops"));
        for (Object child : JsonUtils.list(plan.get("Plans")))
            printPlan(JsonUtils.map(child));
    }
}
