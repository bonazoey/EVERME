package com.example.everme.lab.entity;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_lab.context
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Context {
  // 문맥 메시지 내부 ID. 영구 분석 출처는 source_message_id 사용
  private Long id;

  private String conversationId;

  private Long sourceMessageId;

  private Boolean isActive;

  // 한 메시지의 원문. 질문·답변 한 쌍은 두 행
  private String content;

  // JDBC 호환 타입. 고정 SYSTEM 지침·요약은 실제 메모리 창에 넣지 않음
  private String type;

  // Spring AI 1.1.8 JDBC 저장소 정렬용. 실제 수신 시각은 session_messages에 보존
  private LocalDateTime timestamp;
}
