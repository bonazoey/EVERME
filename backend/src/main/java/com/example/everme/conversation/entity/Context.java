package com.example.everme.conversation.entity;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// context
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Context {
  private Long id;

  // sessions.memory_key와 같은 세션 ID 문자열
  private String conversationId;

  // 원문 session_messages.id. 한 쌍이 USER·ASSISTANT 두 행으로 나뉜다
  private Long sourceMessageId;

  // 최근 20쌍 창에 포함된 문맥만 true
  private Boolean isActive = true;

  private String content;

  // USER, ASSISTANT, SYSTEM, TOOL
  private String type;

  private LocalDateTime timestamp;
}
