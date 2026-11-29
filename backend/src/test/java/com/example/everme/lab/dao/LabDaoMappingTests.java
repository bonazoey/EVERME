package com.example.everme.lab.dao;

import static org.junit.jupiter.api.Assertions.assertTrue;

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
    assertTrue(configuration.hasMapper(LabDao.class));
    for (Method method : LabDao.class.getDeclaredMethods()) {
      assertTrue(Modifier.isAbstract(method.getModifiers()), method.getName());
      if (Modifier.isAbstract(method.getModifiers())) {
        assertTrue(configuration.hasStatement(LabDao.class.getName() + "." + method.getName()),
            method.getName());
      }
    }
  }
}
