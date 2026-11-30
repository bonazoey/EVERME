package com.example.everme.lab.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_lab.vector_store
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VectorStore {
  // 장기 기억 문서 ID. 재시도 시 source_session_record_id로 기존 행 재사용
  private Long id;

  private String ownerEmail;

  // 원문 한 쌍당 한 번만 장기 복사
  private Long sourceSessionRecordId;

  // session_messages.content 원값. 역할 구분과 사용자·AI 원문 보존
  private String content;

  // session_messages.embedding 원값. 재임베딩하지 않음
  private String embedding;

  // owner_email/viewer_email/session_id/message_id/conversation_type/record_type 및 사용자·AI 원문·출처·수신 시각. 선택: kind·occurred_at
  private String metadata;

  private String conversationType;

  // 전체 원문 복사는 NULL 허용. 대화 전체를 FACT로 단정하지 않음
  private String kind;

  private OffsetDateTime createdAt;
}
