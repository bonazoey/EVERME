package com.example.everme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.builder.StaticSqlSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.example.everme.dao.ContextDao;
import com.example.everme.dao.MemberDao;
import com.example.everme.entity.ContextSummaries;

// 실제 DB에는 읽기만 수행하고, 요약 필드 매핑은 고정 SELECT 결과로 확인한다.
@SpringBootTest
class MapperCompatibilityTests {
  @Autowired
  private SqlSessionFactory sessions;

  @Test
  void memberQueriesUseInformationColumn() {
    String email = "schema-check-" + UUID.randomUUID() + "@example.invalid";
    Configuration configuration = sessions.getConfiguration();
    for (String name : List.of("selectMember", "selectMemberForUpdate")) {
      String sql = configuration.getMappedStatement(MemberDao.class.getName() + "." + name)
          .getBoundSql(java.util.Map.of("email", email)).getSql();
      assertTrue(sql.contains("information::text"));
    }
    try (SqlSession session = sessions.openSession()) {
      MemberDao members = session.getMapper(MemberDao.class);
      assertNull(members.selectMember(email));
      assertNull(members.selectMemberForUpdate(email));
    }
  }

  @Test
  void contextSummaryMapsIdentifiersContentAndTimestamp() {
    Configuration configuration = sessions.getConfiguration();
    MappedStatement original = configuration.getMappedStatement(
        ContextDao.class.getName() + ".selectAllContextSummaries");
    assertEquals(ContextSummaries.class, original.getResultMaps().getFirst().getType());
    String id = getClass().getName() + ".summaryFixture";
    String sql = "SELECT 101::bigint AS id, 202::bigint AS session_id, 3::int AS segment_no, "
        + "301::bigint AS start_message_id, 320::bigint AS end_message_id, 'summary'::text AS content, "
        + "TIMESTAMPTZ '2026-12-03 00:00:00+00' AS created_at";
    configuration.addMappedStatement(new MappedStatement.Builder(configuration, id,
        new StaticSqlSource(configuration, sql), SqlCommandType.SELECT)
        .resultMaps(original.getResultMaps()).build());
    try (SqlSession session = sessions.openSession()) {
      ContextSummaries summary = session.selectOne(id);
      assertEquals(101L, summary.getId());
      assertEquals(202L, summary.getSessionId());
      assertEquals(3, summary.getSegmentNo());
      assertEquals(301L, summary.getStartMessageId());
      assertEquals(320L, summary.getEndMessageId());
      assertEquals("summary", summary.getContent());
      assertEquals(OffsetDateTime.parse("2026-12-03T00:00:00Z"), summary.getCreatedAt());
      assertTrue(session.getMapper(ContextDao.class).selectAllContextSummaries(Long.MAX_VALUE).isEmpty());
    }
  }
}
