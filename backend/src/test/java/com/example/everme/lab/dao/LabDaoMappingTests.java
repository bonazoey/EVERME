package com.example.everme.lab.dao;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.everme.dao.MemberDao;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.apache.ibatis.builder.xml.XMLConfigBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

class LabDaoMappingTests {
  // DB 없이 XML namespace와 모든 추상 DAO 메소드의 SQL 연결을 검증한다.
  @Test
  void xmlRegistersDaoAndAllStatements() throws Exception {
    Configuration configuration;
    String resource = "mybatis/mybatis_config.xml";
    try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
      configuration = new XMLConfigBuilder(input).parse();
    }
    for (Class<?> dao : new Class<?>[] {MemberDao.class, LabSessionDao.class, LabMessageDao.class, LabContextDao.class, LabMemoryDao.class, LabProfileDao.class, LabRunDao.class}) {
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
