package com.example.everme.conf;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepositoryDialect;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

// 일반 백엔드의 최근 20쌍을 JDBC ChatMemory로 관리하고 영구 이력은 별도로 보존한다.
@Configuration(proxyBeanMethods = false)
public class ChatMemoryConfiguration {
  // 최근 대화 저장소를 기존 context 테이블에 연결하고 삭제는 비활성화로 처리한다.
  @Bean
  public JdbcChatMemoryRepository chatMemoryRepository(
      JdbcTemplate jdbc, PlatformTransactionManager tx) {
    return JdbcChatMemoryRepository.builder()
        .jdbcTemplate(jdbc)
        .transactionManager(tx)
        .dialect(
            new JdbcChatMemoryRepositoryDialect() {
              // 활성 메시지를 문답 순서대로 읽는 SQL을 제공한다.
              public String getSelectMessagesSql() {
                return "SELECT c.content,c.type FROM context c LEFT JOIN"
                           + " session_messages m ON m.id=c.source_message_id WHERE"
                           + " c.conversation_id=? AND c.is_active ORDER BY m.pair_no, CASE c.type"
                           + " WHEN 'USER' THEN 0 ELSE 1 END,c.timestamp,c.id";
              }

              // 대화 내용과 발화자·시각을 context 테이블에 넣는 SQL을 제공한다.
              public String getInsertMessageSql() {
                return "INSERT INTO context(conversation_id,content,type,timestamp)"
                    + " VALUES(?,?,?,?)";
              }

              // context 테이블에 기록된 대화방 ID 목록을 읽는 SQL을 제공한다.
              public String getSelectConversationIdsSql() {
                return "SELECT DISTINCT conversation_id FROM context";
              }

              // 대화방의 활성 문맥을 지우지 않고 비활성화하는 SQL을 제공한다.
              public String getDeleteMessagesSql() {
                return "UPDATE context SET is_active=false WHERE conversation_id=? AND"
                           + " is_active";
              }
            })
        .build();
  }

  // 최근 대화 메시지를 최대 40개, 일반 문답 기준 20쌍까지 유지하도록 설정한다.
  @Bean
  ChatMemory chatMemory(JdbcChatMemoryRepository repository) {
    return MessageWindowChatMemory.builder()
        .chatMemoryRepository(repository)
        .maxMessages(40)
        .build();
  }
}
