package com.example.everme.conversation.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// sessions
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Sessions {
  // 주제별 대화방 ID. 정보이용자는 서버가 소유자·이용자 조합으로 현재 대화방을 선택
  private Long sessionId;

  // GENERATED ALWAYS AS (session_id::varchar(36)) STORED 예정. JDBC conversation_id의 문자열 FK 대상
  private String memoryKey;

  // 클론 소유자
  private String ownerEmail;

  // 실제 참여자. owner 대화에서는 owner_email와 동일
  private String viewerEmail;

  private String conversationType;

  // 미입력 시 첫 10쌍으로 확정
  private String topic;

  // 고정 분석 구간·session_messages ID·분석 초안·저장 결과·중복 반영 방지 기록. context.id는 영구 근거로 사용하지 않음
  private String analysis;

  private OffsetDateTime createdAt;

  // 논리 삭제된 대화방은 false
  private Boolean isActive = true;
}
