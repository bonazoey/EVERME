package com.example.everme.conversation.entity;

import java.time.OffsetDateTime;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// conversation_search_documents: 검색 문장·벡터·원문 연결을 보관한다.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ConversationSearchDocuments {
  private Long id;
  private Long sessionId;
  private Integer segmentNo;
  private String content;
  // PostgreSQL vector·JSONB의 문자열 표현이다.
  private String embedding;
  private String sources;
  private Integer accessLevel;
  private String status;
  private String sourceFingerprint;
  private Integer indexVersion;
  private OffsetDateTime createdAt;
  private OffsetDateTime updatedAt;
}
