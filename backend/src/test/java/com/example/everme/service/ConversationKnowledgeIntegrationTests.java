package com.example.everme.service;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import com.example.everme.dao.ConversationSearchDao;
import com.example.everme.entity.ConversationSearchDocuments;
import com.example.everme.common.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "knowledge.index.enabled=false")
@Transactional
class ConversationKnowledgeIntegrationTests {
  @Autowired JdbcTemplate jdbc;
  @Autowired ConversationSearchDao dao;
  @Autowired ObjectMapper json;
  @Autowired org.mybatis.spring.SqlSessionTemplate sqlSession;
  private String owner;
  private Long session;
  private String vector;

  @BeforeEach
  void prepare() {
    assertTrue(dao.selectReady(), "knowledge-search.sql 마이그레이션이 필요합니다.");
    owner = jdbc.queryForObject("SELECT email FROM member WHERE is_active ORDER BY email LIMIT 1", String.class);
    session = jdbc.queryForObject("INSERT INTO sessions(owner_email,viewer_email,conversation_type,topic) VALUES(?,?,'owner','knowledge integration') RETURNING session_id", Long.class, owner, owner);
    vector = "[1," + "0,".repeat(1534) + "0]";
  }

  private Long pair(int ordinal, String user, String assistant, int level) {
    return jdbc.queryForObject("INSERT INTO session_messages(session_id,content,embedding,user_text,assistant_text,user_received_at,assistant_received_at,pair_no,status,access_level) VALUES(?,?,CAST(? AS vector),?,?,now(),now(),?,'saved',?) RETURNING id",
        Long.class, session, "USER: " + user + "\nASSISTANT: " + assistant, vector, user, assistant, ordinal, level);
  }

  @Test
  void contextualSearchUsesAllSourcesAndInvalidatesAfterCorrection() {
    Long first = pair(1, "응", "어떤 과일 좋아해?", 1);
    Long second = pair(2, "사과", "그렇구나", 1);
    List<Map<String, Object>> raw = dao.selectAllIndexPairs(session);
    ConversationSearchDocuments document = new ConversationSearchDocuments();
    document.setSessionId(session); document.setSegmentNo(1); document.setContent("좋아하는 과일은 사과"); document.setEmbedding(vector);
    document.setSources(JsonUtils.write(json, List.of(Map.of("message_id", first.toString(), "role", "CONTEXT", "fingerprint", raw.get(0).get("fingerprint")),
        Map.of("message_id", second.toString(), "role", "USER_ASSERTION", "fingerprint", raw.get(1).get("fingerprint")))));
    document.setAccessLevel(1); document.setStatus("READY"); document.setIndexVersion(1); document.setSourceFingerprint("test");
    dao.insertDocument(document);
    List<Map<String, Object>> results = dao.selectAllSearchResults(owner, null, null, 1, true, vector, List.of("사과"), 0);
    assertTrue(hasContext(results));
    jdbc.update("UPDATE session_messages SET user_text='아니' WHERE id=?", first);
    sqlSession.clearCache();
    assertEquals("STALE", jdbc.queryForObject("SELECT status FROM conversation_search_documents WHERE session_id=?", String.class, session));
    assertFalse(hasContext(dao.selectAllSearchResults(owner, null, null, 1, true, vector, List.of("사과"), 0)));
  }

  @Test
  void scopeLevelDeletionAndReadOrderAreAppliedByDatabase() {
    Long first = pair(1, "사과", "과일 이야기", 1);
    Long hidden = pair(2, "민감한 답", "민감한 질문", 4);
    List<Map<String, Object>> results = dao.selectAllSearchResults(owner, null, null, 1, true, vector, List.of("사과"), 0);
    for (Map<String, Object> row : results) assertNotEquals(hidden.toString(), row.get("id"));
    List<Map<String, Object>> window = dao.selectAllWindow(owner, null, first, 0, 2);
    assertEquals(2, window.size());
    assertEquals("과일 이야기", window.get(0).get("assistant_text"));
    assertTrue(dao.selectAllWindow("not-the-owner@example.invalid", null, first, 0, 2).isEmpty());
    jdbc.update("UPDATE session_messages SET metadata=metadata || '{\"deleted_at\":\"now\"}'::jsonb WHERE id=?", first);
    sqlSession.clearCache();
    assertTrue(dao.selectAllWindow(owner, null, first, 0, 2).isEmpty());
  }

  private boolean hasContext(List<Map<String, Object>> rows) {
    for (Map<String, Object> row : rows) {
      if ("CONTEXTUAL".equals(row.get("kind")) && session.longValue() == ((Number) row.get("session_id")).longValue()) return true;
    }
    return false;
  }

  @Test
  void contextualDocumentCannotBypassCurrentSourceLevelOrFingerprint() {
    Long id = pair(1, "검증용사과", "좋아하는 과일을 알려줘", 4);
    String fingerprint = String.valueOf(dao.selectAllIndexPairs(session).getFirst().get("fingerprint"));
    ConversationSearchDocuments document = new ConversationSearchDocuments();
    document.setSessionId(session); document.setSegmentNo(1); document.setContent("검증용사과 취향"); document.setEmbedding(vector);
    document.setSources(JsonUtils.write(json, List.of(Map.of("message_id", id.toString(), "role", "USER_ASSERTION", "fingerprint", fingerprint))));
    document.setAccessLevel(1); document.setStatus("READY"); document.setIndexVersion(1); document.setSourceFingerprint("test");
    dao.insertDocument(document);
    assertFalse(hasContext(dao.selectAllSearchResults(owner, null, null, 1, true, vector, List.of("검증용사과"), 0)));
    assertTrue(hasContext(dao.selectAllSearchResults(owner, null, null, 4, true, vector, List.of("검증용사과"), 0)));
    jdbc.update("UPDATE conversation_search_documents SET sources=jsonb_set(sources,'{0,fingerprint}','\"outdated\"') WHERE session_id=?", session);
    sqlSession.clearCache();
    assertFalse(hasContext(dao.selectAllSearchResults(owner, null, null, 4, true, vector, List.of("검증용사과"), 0)));
  }

  @Test
  void recentSearchExcludesOldestPairButAllSearchCanFindIt() {
    Long first = pair(1, "최근범위검증키", "기록", 1);
    jdbc.update("INSERT INTO session_messages(session_id,content,embedding,user_text,assistant_text,user_received_at,assistant_received_at,pair_no,status,access_level) SELECT ?, '다른 기록',CAST(? AS vector),'다른 기록','응',now(),now(),n,'saved',1 FROM generate_series(2,101) n", session, vector);
    sqlSession.clearCache();
    for (Map<String, Object> row : dao.selectAllSearchResults(owner, null, null, 4, true, vector, List.of("최근범위검증키"), 0)) assertNotEquals(first.toString(), row.get("id"));
    boolean found = false;
    for (Map<String, Object> row : dao.selectAllSearchResults(owner, null, null, 4, false, vector, List.of("최근범위검증키"), 0)) if (first.toString().equals(row.get("id"))) found = true;
    assertTrue(found);
  }
}
