package com.example.everme.conversation.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// session_messages
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SessionMessages {
  // 영구 대화 쌍 ID. 분석·요약·장기 기억의 출처
  private Long id;

  private Long sessionId;

  // USER/ASSISTANT 역할이 구분된 질문·응답 전체 원문
  private String content;

  // owner는 사용자 발언, viewer는 질문·응답 쌍을 임베딩. viewer 검색은 해당 대화방으로 제한. 미준비 시 NULL
  private String embedding;

  // VectorStore 검색용 owner_email/viewer_email/session_id/message_id는 10진 ID 문자열, conversation_type은 owner/viewer. 서버가 sessions 기준으로 설정. 선택: synthetic·시각 의미·응답 부가 정보
  private String metadata;

  private String userText;

  private String assistantText;

  // 질문 수신 시각. 합성 데이터는 요청 시각과 synthetic 표시를 함께 기록
  private OffsetDateTime userReceivedAt;

  // 응답 수신 시각. 질문·응답의 실제 사건 발생 시각을 뜻하지 않음
  private OffsetDateTime assistantReceivedAt;

  private OffsetDateTime createdAt;

  // 소유자 전체 세션의 최근 100쌍 선정용 전역 증가 순번. 공백 허용
  private Long sequenceNo;

  // 대화방 내 1부터 시작하는 완료 대화 쌍 순번. 서버가 세션 잠금으로 할당
  private Long pairNo;

  private String status;
  private Integer accessLevel;
}
