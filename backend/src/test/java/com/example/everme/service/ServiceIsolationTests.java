package com.example.everme.service;

import com.example.everme.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.regex.Pattern;
import org.apache.ibatis.builder.xml.XMLConfigBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ServiceIsolationTests {
  @Test
  void normalJavaCodeHasNoLabPackageOrResourceDependency() throws Exception {
    Path root = Path.of("src/main/java/com/example/everme");
    Pattern labPackage = Pattern.compile("com\\.example\\.everme\\.lab\\b");
    try (var paths = Files.walk(root)) {
      for (Path path : (Iterable<Path>) paths::iterator) {
        if (!path.toString().endsWith(".java") || path.startsWith(root.resolve("lab"))) continue;
        String source = Files.readString(path);
        assertFalse(labPackage.matcher(source).find(), path + " depends on a Lab class");
        assertFalse(source.contains("\"clone-lab/"), path + " reads a Lab resource");
      }
    }
  }

  @Test
  void normalMybatisConfigurationDoesNotRegisterLabMappers() throws Exception {
    Configuration config = configuration("mybatis/mybatis_config.xml");
    for (String statement : config.getMappedStatementNames()) {
      assertFalse(statement.startsWith("com.example.everme.lab."), statement);
    }
    for (Class<?> mapper : config.getMapperRegistry().getMappers()) {
      assertFalse(mapper.getName().startsWith("com.example.everme.lab."), mapper.getName());
    }
    assertTrue(config.hasStatement("com.example.everme.dao.ProfileDao.insertCloneAssessment"));
    assertTrue(config.hasStatement("com.example.everme.dao.MessageDao.selectAllAssessmentSources"));
  }

  @Test
  void labProfileHasSeparateConfigurationAndCatalog() throws Exception {
    Properties properties = new Properties();
    try (InputStream input = getClass().getClassLoader().getResourceAsStream("application-clone-lab.properties")) {
      properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));
    }
    assertEquals("classpath:mybatis/lab/mybatis_config.xml", properties.getProperty("mybatis.config-location"));
    Configuration lab = configuration("mybatis/lab/mybatis_config.xml");
    assertTrue(lab.hasStatement("com.example.everme.lab.dao.LabSessionDao.selectAllOwnerSessions"));
    assertNotNull(getClass().getClassLoader().getResource("clone-lab/catalog.json"));
    Catalog normal = Catalog.load(new ObjectMapper());
    assertEquals(140, normal.codes().size());
    assertEquals(7, normal.domains().size());
    assertNotNull(getClass().getClassLoader().getResource("analysis/catalog.json"));
  }

  private Configuration configuration(String resource) throws Exception {
    try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
      assertNotNull(input, resource);
      return new XMLConfigBuilder(input).parse();
    }
  }
}
