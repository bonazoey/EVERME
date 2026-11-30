package com.example.everme.dao;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.everme.dao.MemberDao;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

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
    for (Class<?> dao : new Class<?>[] {MemberDao.class, SessionDao.class, MessageDao.class, ContextDao.class, MemoryDao.class, ProfileDao.class, RunDao.class}) {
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
