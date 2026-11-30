package com.example.everme.conf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;

class AiConfigurationTests {
  // 일반 설정은 DB 제품 확인 외의 SQL 실행 없이 AI 기반 객체를 구성한다.
  @Test
  void normalConfigurationRegistersInfrastructureWithoutDatabaseWrites() throws Exception {
    DataSource dataSource = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    DatabaseMetaData metadata = mock(DatabaseMetaData.class);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.getMetaData()).thenReturn(metadata);
    when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");
    JdbcTemplate jdbc = new JdbcTemplate(dataSource);
    runner(jdbc).withPropertyValues(
        "spring.ai.openai.api-key=config-test-key",
        "spring.ai.openai.chat.options.model=config-test-answer").run(context -> {
      assertThat(context).hasNotFailed().hasSingleBean(Ai.class)
          .hasSingleBean(ChatMemory.class).hasSingleBean(AiSchemas.class)
          .hasSingleBean(Catalog.class).doesNotHaveBean(ApplicationRunner.class);
      assertThat(context).hasBean("sessionMessageStore").hasBean("memoryStore")
          .hasBean("chatModel").hasBean("responsesChatModel").hasBean("embeddingModel");
      assertThat(context.getBean(Ai.class).models()).containsEntry("answer", "config-test-answer");
      verify(connection, never()).createStatement();
      verify(connection, never()).prepareStatement(anyString());
    });
  }

  // Lab 프로필에서는 일반 설정이 중복 활성화되지 않는다.
  @Test
  void normalConfigurationIsDisabledForLab() {
    runner(mock(JdbcTemplate.class)).withPropertyValues("spring.profiles.active=clone-lab")
        .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(Ai.class)
            .doesNotHaveBean(ChatMemory.class).doesNotHaveBean("sessionMessageStore"));
  }

  private ApplicationContextRunner runner(JdbcTemplate jdbc) {
    return new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withBean(JdbcTemplate.class, () -> jdbc)
        .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
        .withUserConfiguration(AiConfiguration.class, AnalysisConfiguration.class,
            ChatMemoryConfiguration.class, VectorConfiguration.class);
  }
}
