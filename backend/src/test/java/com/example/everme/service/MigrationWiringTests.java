package com.example.everme.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.CloneTools;
import com.example.everme.conf.AiConfiguration;
import com.example.everme.conf.AnalysisConfiguration;
import com.example.everme.conf.ChatMemoryConfiguration;
import com.example.everme.conf.VectorConfiguration;
import com.example.everme.dao.ContextDao;
import com.example.everme.dao.EvidenceDao;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.MessageWriter;
import com.example.everme.support.Pipeline;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

class MigrationWiringTests {
  // 일반 서비스 그래프가 연결되고 실험 기능은 기본 비활성인지 검사한다.
  @Test
  void normalServicesConnectWithoutTestFeatures() throws Exception {
    Connection connection = connection();
    runner(connection).run(context -> {
      assertThat(context).hasNotFailed().hasSingleBean(OwnerConversationService.class)
          .hasSingleBean(CloneConversationService.class).hasSingleBean(AnalysisService.class)
          .hasSingleBean(ProfileService.class).hasSingleBean(ContextService.class)
          .hasSingleBean(MemoryService.class).hasSingleBean(CloneTools.class)
          .doesNotHaveBean(RunService.class).doesNotHaveBean(ExperimentService.class)
          .doesNotHaveBean(Pipeline.class)
          .doesNotHaveBean(ApplicationRunner.class);
      verify(connection, never()).prepareStatement(anyString());
      verify(connection, never()).createStatement();
    });
  }

  // 명시적 테스트 프로필에서만 실험 코드가 연결되며 시작 시 자동 실행하지 않는다.
  @Test
  void testProfileRegistersExperimentalFeaturesWithoutStartingRun() throws Exception {
    Connection connection = connection();
    runner(connection).withPropertyValues("spring.profiles.active=migration-test")
        .run(context -> {
          assertThat(context).hasNotFailed().hasSingleBean(RunService.class)
              .hasSingleBean(ExperimentService.class).hasSingleBean(Pipeline.class)
              .doesNotHaveBean(ApplicationRunner.class);
          verify(connection, never()).prepareStatement(anyString());
          verify(connection, never()).createStatement();
        });
  }

  private Connection connection() throws Exception {
    Connection connection = mock(Connection.class);
    DatabaseMetaData metadata = mock(DatabaseMetaData.class);
    when(connection.getMetaData()).thenReturn(metadata);
    when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");
    return connection;
  }

  private ApplicationContextRunner runner(Connection connection) throws Exception {
    DataSource source = mock(DataSource.class);
    when(source.getConnection()).thenReturn(connection);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    return new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withBean(JdbcTemplate.class, () -> new JdbcTemplate(source))
        .withBean(PlatformTransactionManager.class, () -> transactions)
        .withBean(TransactionTemplate.class, () -> new TransactionTemplate(transactions))
        .withBean(MemberDao.class, () -> mock(MemberDao.class))
        .withBean(SessionDao.class, () -> mock(SessionDao.class))
        .withBean(MessageDao.class, () -> mock(MessageDao.class))
        .withBean(ContextDao.class, () -> mock(ContextDao.class))
        .withBean(MemoryDao.class, () -> mock(MemoryDao.class))
        .withBean(ProfileDao.class, () -> mock(ProfileDao.class))
        .withBean(RunDao.class, () -> mock(RunDao.class))
        .withBean(EvidenceDao.class, () -> mock(EvidenceDao.class))
        .withUserConfiguration(AiConfiguration.class, AnalysisConfiguration.class,
            ChatMemoryConfiguration.class, VectorConfiguration.class, MemberDataService.class,
            OwnerConversationService.class, CloneConversationService.class, AnalysisService.class,
            ProfileService.class, ContextService.class, MemoryService.class, CloneTools.class,
            MessageWriter.class, Validation.class, Pipeline.class, RunService.class,
            ExperimentService.class);
  }
}
