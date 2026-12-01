package com.example.everme.service;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AssessmentSqlMappingTests {
  @Test
  void parsesAssessmentWritesAndScopedEvidenceQuery() throws Exception {
    Configuration config = new Configuration();
    for (String name : List.of("CloneAssessmentsMapper.xml", "SessionMessagesMapper.xml")) {
      String resource = "mybatis/mapper/" + name;
      try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
        new XMLMapperBuilder(input, config, resource, config.getSqlFragments()).parse();
      }
    }
    assertTrue(config.hasStatement("com.example.everme.dao.ProfileDao.insertCloneAssessment"));
    assertTrue(config.hasStatement("com.example.everme.dao.ProfileDao.insertCloneAssessmentDomain"));
    String sql = config.getMappedStatement("com.example.everme.dao.MessageDao.selectAllAssessmentSources")
        .getBoundSql(Map.of("ownerEmail", "owner", "ids", List.of(1L, 2L))).getSql();
    assertTrue(sql.contains("s.owner_email = ?"));
    assertTrue(sql.contains("s.conversation_type = 'owner'"));
  }
}
