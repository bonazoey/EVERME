package com.example.everme.dao;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.everme.dao.MemberDao;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLConfigBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class DaoMappingTests {
  // DB 없이 XML namespace와 모든 추상 DAO 메소드의 SQL 연결을 검증한다.
  @Test
  void xmlRegistersDaoAndAllStatements() throws Exception {
    Configuration configuration;
    String resource = "mybatis/mybatis_config.xml";
    try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
      configuration = new XMLConfigBuilder(input).parse();
    }
    // 같은 이름의 엔티티는 일반 패키지만 별칭으로 등록해 충돌을 방지한다.
    assertEquals(com.example.everme.entity.Sessions.class,
        configuration.getTypeAliasRegistry().resolveAlias("Sessions"));
    // 일반·Lab 쿼리와 공용 시퀀스 조회가 서로 다른 스키마를 명시하는지 확인한다.
    Map<String, Object> parameters = Map.of("ownerEmail", "schema@example.test", "sessionId", 1L);
    String normalSql = configuration.getMappedStatement(SessionDao.class.getName() + ".selectOwnerSession")
        .getBoundSql(parameters).getSql();
    String labSql = configuration.getMappedStatement(
        "com.example.everme.lab.dao.LabSessionDao.selectOwnerSession").getBoundSql(parameters).getSql();
    assertTrue(normalSql.contains("public.sessions"));
    assertTrue(labSql.contains("clone_lab.sessions"));
    var sequence = configuration.getMappedStatement(MemberDao.class.getName() + ".selectNextSerialValue")
        .getBoundSql(Map.of("schemaName", "public", "tableName", "sessions", "columnName", "session_id"));
    assertEquals("schemaName", sequence.getParameterMappings().getFirst().getProperty());
    for (Class<?> dao : new Class<?>[] {MemberDao.class, SessionDao.class, MessageDao.class, ContextDao.class, MemoryDao.class, ProfileDao.class, RunDao.class, InvitationDao.class, AccessGrantDao.class, EvidenceDao.class}) {
    assertTrue(configuration.hasMapper(dao));
    for (Method method : dao.getDeclaredMethods()) {
      assertTrue(Modifier.isAbstract(method.getModifiers()), method.getName());
      if (Modifier.isAbstract(method.getModifiers())) {
        assertTrue(configuration.hasStatement(dao.getName() + "." + method.getName()),
            method.getName());
      }
    }
    }
  }
}
