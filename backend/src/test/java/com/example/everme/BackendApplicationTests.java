package com.example.everme;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "knowledge.index.enabled=false")
class BackendApplicationTests {

    // 컨텍스트 검증 중 운영 작업 큐나 유료 AI가 실행되지 않도록 스케줄러·모델을 대체한다.
    @org.springframework.test.context.bean.override.mockito.MockitoBean(name = "taskScheduler")
    org.springframework.scheduling.TaskScheduler scheduler;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    com.example.everme.ai.Ai ai;

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired
    com.example.everme.clone.dao.AnalysisJobDao jobs;
    @org.springframework.beans.factory.annotation.Autowired
    org.mybatis.spring.SqlSessionTemplate sql;
    @org.springframework.beans.factory.annotation.Autowired
    com.example.everme.conversation.dao.SessionsDao sessions;
    @org.springframework.beans.factory.annotation.Autowired
    com.example.everme.conversation.dao.SessionMessagesDao messages;
    @org.springframework.beans.factory.annotation.Autowired
    com.example.everme.conversation.service.SessionService sessionService;
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping routes;

    @Test
    void renamedDaoMethodsAllHaveMappedStatements() {
        var configuration = sql.getConfiguration();
        for (Class<?> mapper : configuration.getMapperRegistry().getMappers()) {
            for (var method : mapper.getDeclaredMethods()) {
                org.junit.jupiter.api.Assertions.assertTrue(configuration.hasStatement(mapper.getName() + "." + method.getName()),
                        mapper.getSimpleName() + "." + method.getName());
            }
        }
    }

    @Test
    void shortenedRoutesUseExpectedMethodsAndPreserveGoogleCallback() {
        java.util.Set<String> actual = new java.util.HashSet<>();
        for (var mapping : routes.getHandlerMethods().keySet()) {
            for (String pattern : mapping.getPatternValues()) {
                for (var method : mapping.getMethodsCondition().getMethods()) actual.add(method.name() + " " + pattern);
            }
        }
        for (String route : java.util.List.of("GET /api/access/history", "GET /api/access/history/viewers",
                "POST /api/access/changes", "PATCH /api/access/members/{memberId}/level",
                "PATCH /api/access/groups/{groupId}/level", "GET /api/member/oauth/google/connection",
                "POST /api/member/oauth/google/connection", "DELETE /api/member/oauth/google/connection",
                "GET /api/member/oauth/google/callback", "POST /api/viewer/voice-input",
                "GET /api/viewer/{conversationId}/context")) {
            org.junit.jupiter.api.Assertions.assertTrue(actual.contains(route), route);
        }
        for (String route : actual) {
            org.junit.jupiter.api.Assertions.assertFalse(route.contains("/clone/access-history")
                    || route.endsWith("/connection/start") || route.endsWith("/connection/delete")
                    || route.endsWith("/members/changes") || route.endsWith("/speech-recognitions")
                    || route.endsWith("/speech")
                    || route.endsWith("/viewer/{conversationId}/summary"), route);
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void viewerTitleAndDeletionMappersPreserveScopeAndInvalidateDerivedData() {
        // 운영 테이블 대신 트랜잭션 종료 시 사라지는 독립 스키마에서 실제 매퍼를 검증한다.
        String schema = "viewer_test_" + java.util.UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET LOCAL search_path TO " + schema + ", public");
        jdbc.execute("CREATE TABLE member(email text PRIMARY KEY,name text,is_active boolean DEFAULT true,information jsonb DEFAULT '{}',profile_version bigint DEFAULT 0)");
        jdbc.execute("CREATE TABLE sessions(session_id bigint PRIMARY KEY,owner_email text,viewer_email text,conversation_type text,topic text,analysis jsonb DEFAULT '{}',memory_key text,is_active boolean DEFAULT true,created_at timestamptz DEFAULT now())");
        jdbc.execute("CREATE TABLE session_messages(id bigint PRIMARY KEY,session_id bigint,user_text text,assistant_text text,metadata jsonb DEFAULT '{}',pair_no bigint,sequence_no bigint,status text,embedding text,created_at timestamptz DEFAULT now())");
        jdbc.execute("CREATE TABLE context(id bigint PRIMARY KEY,conversation_id text,source_message_id bigint,is_active boolean)");
        jdbc.execute("CREATE TABLE context_summaries(id bigint PRIMARY KEY,session_id bigint,segment_no int,content text,start_message_id bigint,end_message_id bigint,created_at timestamptz DEFAULT now())");
        jdbc.execute("CREATE TABLE access_grants(owner_email text,viewer_email text,status text,max_access_level int)");
        jdbc.update("INSERT INTO member(email,name) VALUES('owner','Owner'),('viewer','Viewer')");
        jdbc.update("INSERT INTO sessions(session_id,owner_email,viewer_email,conversation_type,memory_key,analysis) VALUES(1,'owner','viewer','viewer','1','{\"version\":2}'),(2,'owner','owner','owner','2','{}')");
        jdbc.update("INSERT INTO session_messages(id,session_id,user_text,assistant_text,pair_no,sequence_no,status) VALUES(7,1,'one','answer',1,1,'saved'),(8,1,'two','answer',2,2,'saved')");
        jdbc.update("INSERT INTO context VALUES(1,'1',7,true),(2,'1',8,true)");
        jdbc.update("INSERT INTO context_summaries(id,session_id,segment_no,content,start_message_id,end_message_id) VALUES(1,1,1,'stale',7,8)");
        for (int segment = 1; segment <= 7; segment++) {
            jdbc.update("INSERT INTO context_summaries(id,session_id,segment_no,content,start_message_id,end_message_id) VALUES(?,2,?,'summary',1,20)",
                    10 + segment, segment);
        }
        var contextDao = sql.getMapper(com.example.everme.conversation.dao.ContextDao.class);
        contextDao.deleteOldContextSummaries(2L);
        var summaries = contextDao.selectAllContextSummaries(2L);
        org.junit.jupiter.api.Assertions.assertEquals(5, summaries.size());
        org.junit.jupiter.api.Assertions.assertEquals(3, summaries.getFirst().getSegmentNo());
        org.junit.jupiter.api.Assertions.assertEquals(0, sessions.updateViewerSessionTopic("owner", "other", 1L, "wrong"));
        org.junit.jupiter.api.Assertions.assertEquals(0, sessions.updateViewerSessionTopic("owner", "owner", 2L, "wrong"));
        org.junit.jupiter.api.Assertions.assertEquals(1, sessions.updateOwnerSessionAutoTopic(ownerSession(2L, "owner auto")));
        org.junit.jupiter.api.Assertions.assertEquals(1, sessions.updateOwnerSessionTopic(ownerSession(2L, "owner manual")));
        org.junit.jupiter.api.Assertions.assertEquals(0, sessions.updateOwnerSessionAutoTopic(ownerSession(2L, "late owner auto")));
        org.junit.jupiter.api.Assertions.assertEquals(1, sessions.updateViewerSessionAutoTopic("owner", "viewer", 1L, "auto title"));
        org.junit.jupiter.api.Assertions.assertEquals(1, sessions.updateViewerSessionTopic("owner", "viewer", 1L, "manual title"));
        org.junit.jupiter.api.Assertions.assertEquals(0, sessions.updateViewerSessionAutoTopic("owner", "viewer", 1L, "late auto title"));
        org.junit.jupiter.api.Assertions.assertEquals("manual title", sessions.selectViewerSession(1L, "owner", "viewer").get("topic"));
        org.junit.jupiter.api.Assertions.assertEquals(0, messages.deleteViewerMessage("owner", "other", 1L, 7L));
        org.junit.jupiter.api.Assertions.assertEquals(0, messages.deleteViewerMessage("owner", "viewer", 1L, 99L));
        org.junit.jupiter.api.Assertions.assertFalse(sessionService.deactivateViewerMessage("owner", "viewer", 1L, 7L));
        org.junit.jupiter.api.Assertions.assertEquals(1, messages.selectAllViewerMessages("owner", "viewer", 1L).size());
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM context_summaries WHERE session_id=1", Integer.class));
        org.junit.jupiter.api.Assertions.assertFalse(jdbc.queryForObject("SELECT is_active FROM context WHERE source_message_id=7", Boolean.class));
        org.junit.jupiter.api.Assertions.assertEquals(3L, jdbc.queryForObject("SELECT (analysis->>'version')::bigint FROM sessions WHERE session_id=1", Long.class));
        org.junit.jupiter.api.Assertions.assertTrue(sessionService.deactivateViewerMessage("owner", "viewer", 1L, 8L));
        org.junit.jupiter.api.Assertions.assertNull(sessions.selectViewerSession(1L, "owner", "viewer"));
        org.junit.jupiter.api.Assertions.assertTrue(messages.selectAllViewerMessages("owner", "viewer", 1L).isEmpty());
        org.junit.jupiter.api.Assertions.assertTrue(sessions.selectAllViewerSessions("viewer").isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM session_messages", Integer.class));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void persistentJobMigrationLeaseRecoveryAndRetryAreTransactional() throws Exception {
        // 독립 스키마와 DDL까지 롤백해 실행 DB의 작업·평가 자료를 변경하지 않는다.
        String schema = "job_test_" + java.util.UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        // public의 기존 작업 테이블이 to_regclass에 잡히지 않도록 완전히 격리한다.
        jdbc.execute("SET LOCAL search_path TO " + schema);
        jdbc.execute("CREATE TABLE member(email varchar(254) PRIMARY KEY,is_active boolean DEFAULT true)");
        jdbc.execute("CREATE TABLE clone_assessments(id bigserial PRIMARY KEY)");
        jdbc.update("INSERT INTO member(email) VALUES('test@example.invalid')");
        var resource = new org.springframework.core.io.FileSystemResource("db/sql/analysis-jobs.sql");
        String migration = resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("BEGIN;", "").replace("COMMIT;", "");
        jdbc.execute(migration);
        Long id = jobs.insertJob("test@example.invalid", 1, 1, 0);
        jobs.insertAnalysisItem(id, 0, "{\"turns\":[]}");
        jobs.insertAssessmentItem(id, 0, "{\"profile\":{\"version\":1}}");
        var oldToken = java.util.UUID.randomUUID();
        var newToken = java.util.UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertEquals(true, jobs.selectJob(id, "test@example.invalid").get("resumable"));
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateClaimAnalysis(id, oldToken));
        org.junit.jupiter.api.Assertions.assertEquals(false, jobs.selectJob(id, "test@example.invalid").get("resumable"));
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateClaimAnalysis(id, newToken));
        jdbc.update("UPDATE analysis_jobs SET analysis_until=now()-interval '1 second' WHERE id=?", id);
        sql.clearCache();
        org.junit.jupiter.api.Assertions.assertEquals(true, jobs.selectJob(id, "test@example.invalid").get("resumable"));
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateClaimAnalysis(id, newToken));
        var activeJob = jobs.selectIncompleteJob("test@example.invalid");
        org.junit.jupiter.api.Assertions.assertEquals(id, activeJob.getId());
        org.junit.jupiter.api.Assertions.assertEquals("test@example.invalid", activeJob.getOwnerEmail());
        org.junit.jupiter.api.Assertions.assertEquals(newToken, activeJob.getAnalysisToken());
        org.junit.jupiter.api.Assertions.assertNotNull(activeJob.getAnalysisUntil());
        org.junit.jupiter.api.Assertions.assertNotNull(activeJob.getCreatedAt());
        org.junit.jupiter.api.Assertions.assertNull(activeJob.getAssessmentToken());
        org.junit.jupiter.api.Assertions.assertEquals(1, activeJob.getAnalysisTotal());
        org.junit.jupiter.api.Assertions.assertEquals(false, activeJob.getFollowUp());
        jobs.updateRelease(id, oldToken);
        org.junit.jupiter.api.Assertions.assertEquals(newToken, jobs.selectJobForUpdate(id).get("analysis_token"));
        org.junit.jupiter.api.Assertions.assertNull(jobs.selectJob(id, "other@example.invalid"));
        var analysisItem = jobs.selectAllAnalysisItems(id).get(0);
        org.junit.jupiter.api.Assertions.assertEquals(id, analysisItem.getJobId());
        org.junit.jupiter.api.Assertions.assertEquals("ANALYSIS", analysisItem.getKind());
        org.junit.jupiter.api.Assertions.assertEquals(0, analysisItem.getOrdinal());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("turns", java.util.List.of()),
                new com.fasterxml.jackson.databind.ObjectMapper().readValue(analysisItem.getPayload(), java.util.Map.class));
        org.junit.jupiter.api.Assertions.assertNull(analysisItem.getResult());
        Long analysisId = analysisItem.getId();
        jobs.updateAnalysisResult(analysisId, "{\"observations\":[]}");
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("observations", java.util.List.of()),
                new com.fasterxml.jackson.databind.ObjectMapper().readValue(jobs.selectAllAnalysisItems(id).get(0).getResult(), java.util.Map.class));
        jobs.updateAnalysisStatus(analysisId, "completed", null);
        var evaluationItem = jobs.selectAllAssessmentItems(id).get(0);
        org.junit.jupiter.api.Assertions.assertEquals("ASSESSMENT", evaluationItem.getKind());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("profile", java.util.Map.of("version", 1)),
                new com.fasterxml.jackson.databind.ObjectMapper().readValue(evaluationItem.getPayload(), java.util.Map.class));
        Long evaluationId = evaluationItem.getId();
        jobs.updateAssessmentStatus(evaluationId, "failed", "simulated_failure");
        jobs.updateFailed(id);
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateCompleted(id));
        jobs.updateResume(id);
        org.junit.jupiter.api.Assertions.assertTrue(jobs.selectAllAnalysisItems(id).isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals("pending", jobs.selectAllAssessmentItems(id).get(0).getStatus());
        jobs.updateAssessmentStatus(evaluationId, "completed", null);
        jdbc.update("INSERT INTO clone_assessments(assessment_item_id) VALUES(?)", evaluationId);
        org.junit.jupiter.api.Assertions.assertNotNull(jobs.selectAssessmentId(evaluationId));
        org.junit.jupiter.api.Assertions.assertEquals(1, jobs.updateCompleted(id));
        org.junit.jupiter.api.Assertions.assertEquals(0, jobs.updateCompleted(id));
        org.junit.jupiter.api.Assertions.assertNull(jobs.selectIncompleteJob("test@example.invalid"));
        org.junit.jupiter.api.Assertions.assertEquals("completed", jobs.selectLatestJob("test@example.invalid").getStatus());
    }

	@Test
	void contextLoads() {
	}

    @Test
    void globalErrorsCoverMemberApisAndPreserveValidationContract() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(
                (org.springframework.web.context.WebApplicationContext) routes.getApplicationContext()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/member/sessions"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").exists());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/member/login")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnprocessableEntity())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").value("입력한 정보를 확인해 주세요."));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/member/login")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").exists());
    }


    // owner 회원의 대화방 엔티티를 만든다.
    private static com.example.everme.conversation.entity.Sessions ownerSession(Long sessionId, String topic) {
        com.example.everme.conversation.entity.Sessions session = new com.example.everme.conversation.entity.Sessions();
        session.setSessionId(sessionId);
        session.setOwnerEmail("owner");
        session.setTopic(topic);
        return session;
    }
}
