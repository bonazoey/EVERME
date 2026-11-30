package com.example.everme.conf;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepositoryDialect;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

// 일반 백엔드의 최근 20쌍을 JDBC ChatMemory로 관리하고 영구 이력은 별도로 보존한다.
@Configuration(proxyBeanMethods = false)
@Profile("!clone-lab")
public class ChatMemoryConfiguration {
  // 기존 context 테이블과 논리 삭제 규칙을 JDBC 저장소에 연결한다.
  @Bean
  public JdbcChatMemoryRepository chatMemoryRepository(
      JdbcTemplate jdbc, PlatformTransactionManager tx) {
    return JdbcChatMemoryRepository.builder()
        .jdbcTemplate(jdbc)
        .transactionManager(tx)
        .dialect(
            new JdbcChatMemoryRepositoryDialect() {
              public String getSelectMessagesSql() {
                return "SELECT c.content,c.type FROM clone_lab.context c LEFT JOIN"
                           + " clone_lab.session_messages m ON m.id=c.source_message_id WHERE"
                           + " c.conversation_id=? AND c.is_active ORDER BY m.pair_no, CASE c.type"
                           + " WHEN 'USER' THEN 0 ELSE 1 END,c.timestamp,c.id";
              }

              public String getInsertMessageSql() {
                return "INSERT INTO clone_lab.context(conversation_id,content,type,timestamp)"
                    + " VALUES(?,?,?,?)";
              }

              public String getSelectConversationIdsSql() {
                return "SELECT DISTINCT conversation_id FROM clone_lab.context";
              }

              public String getDeleteMessagesSql() {
                return "UPDATE clone_lab.context SET is_active=false WHERE conversation_id=? AND"
                           + " is_active";
              }
            })
        .build();
  }

  // 일반 질문·답변 기준 최대 20쌍인 40개 메시지를 유지한다.
  @Bean
  ChatMemory chatMemory(JdbcChatMemoryRepository repository) {
    return MessageWindowChatMemory.builder()
        .chatMemoryRepository(repository)
        .maxMessages(40)
        .build();
  }
}
