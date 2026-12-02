package com.example.everme.service;

import java.io.InputStream;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContextLogicalDeletionTests {
  @Test
  void inactiveSessionsAreExcludedFromAnalysisAndMemorySources() throws Exception {
    Configuration configuration = new Configuration();
    for (String mapper : new String[]{"SessionsMapper", "SessionMessagesMapper", "VectorStoreMapper"}) {
      String resource = "mybatis/mapper/" + mapper + ".xml";
      try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
        assertNotNull(input);
        new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
      }
    }
    Map<String, Object> parameters = Map.of("ownerEmail", "owner", "sessionId", 42L, "ids", java.util.List.of(7L));
    for (String method : new String[]{"SessionDao.selectAllOwnerSessions", "SessionDao.selectOwnerSession",
        "MessageDao.selectUserMessageCount", "MessageDao.selectAllSavedSources", "MessageDao.selectAllAssessmentSources",
        "MessageDao.selectAllSessionPairs", "MessageDao.selectAllSessionMessages", "MessageDao.selectAllRecentOwnerMessages",
        "MemoryDao.selectActiveArchivedMessageIds", "MemoryDao.selectExportMemories"}) {
      String sql = configuration.getMappedStatement("com.example.everme.dao." + method).getBoundSql(parameters).getSql();
      assertTrue(sql.contains("is_active=true"), method);
      assertFalse(sql.contains("s.deleted_at"), method);
    }
    for (String method : new String[]{"deactivateOwnerSession", "deactivateEmptyOwnerSession"}) {
      MappedStatement statement = configuration.getMappedStatement("com.example.everme.dao.SessionDao." + method);
      assertEquals(SqlCommandType.UPDATE, statement.getSqlCommandType());
      assertTrue(statement.getBoundSql(parameters).getSql().contains("SET is_active=false"));
    }
  }

  @Test
  void deletingMessageOrConversationPreservesContextRows() throws Exception {
    Configuration configuration = new Configuration();
    String resource = "mybatis/mapper/ContextMapper.xml";
    try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
      assertNotNull(input);
      new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
    }
    for (String name : new String[]{"deactivateMessageContext", "deactivateSessionContext"}) {
      MappedStatement statement = configuration.getMappedStatement("com.example.everme.dao.ContextDao." + name);
      assertEquals(SqlCommandType.UPDATE, statement.getSqlCommandType());
      String sql = statement.getBoundSql(Map.of("messageId", 7L, "sessionId", 42L)).getSql();
      assertTrue(sql.contains("SET is_active=false"));
      assertTrue(sql.contains(name.equals("deactivateMessageContext")
          ? "WHERE source_message_id=" : "WHERE conversation_id="));
    }
  }
}
