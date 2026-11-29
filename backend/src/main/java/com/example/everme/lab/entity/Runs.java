package com.example.everme.lab.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_lab.runs
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Runs {
  // DB 시퀀스로 발급하는 자동 실행 ID
  private Long runId;

  // 프로필을 생성·갱신할 클론 소유자
  private Long cloneOwnerId;

  // 실행 하나가 이어 쓰는 owner 세션. 재개 시 동일 실행·세션을 사용
  private Long sessionId;

  // 실행 방식의 버전. 실행 시작 후 변경하지 않음
  private String mode;

  // 실행 시작 시 주제 스냅샷
  private String topic;

  private String status;

  // 실패·중단 원인. 비밀 키 등 민감 정보를 포함하지 않음
  private String error;

  // 목표 대화 쌍 수. 현재 10쌍 구간 처리에 맞춰 10의 배수
  private Integer targetPairs;

  // DB에 원문·구간 등록을 완료한 누적 쌍 수. 생성 예약은 포함하지 않음
  private Integer generatedPairs;

  // 분석 초안을 저장한 누적 쌍 수
  private Integer analyzedPairs;

  // 프로필·기억·구간 처리를 저장 완료한 누적 쌍 수. 최종 진행률 기준
  private Integer savedPairs;

  private Long inputTokens;

  private Long outputTokens;

  // 입력 토큰 중 캐시된 토큰. input_tokens에 별도로 더하지 않음
  private Long cachedTokens;

  // 텍스트 LLM 호출 시간 합계. 병행 실행으로 실제 활성 시간보다 클 수 있음
  private Long llmElapsedMs;

  // 지난 활성 구간의 누적 실제 경과 시간. 조회 시 현재 활성 구간 시간을 추가 계산
  private Long wallElapsedMs;

  private Integer retryCount;

  // 시작 시 고정한 단계별 모델·추론 강도·프롬프트/카탈로그/갱신 정책 버전·데이터셋 식별자 등 비교 조건
  private String config;

  // generation/analysis 단계·생성 예약 범위·고정 구간 ID 등 복구 부가 정보. 상태·진행 수·사용량 컬럼을 중복 저장하지 않음
  private String state;

  // 완료 당시 140개 점수·가중치·프로필 버전·근거 확보율·평가 결과. 이후 사용자 프로필이 바뀌어도 유지
  private String result;

  private OffsetDateTime createdAt;

  // 현재 활성 구간 시작 시각. running/stopping에서만 존재하며 재개 시 새로 설정
  private OffsetDateTime activeSince;

  // 마지막 진행 체크포인트 시각. 재시작 복구 시 비활성 시간을 실행 시간에 포함하지 않도록 사용
  private OffsetDateTime heartbeatAt;

  // completed 또는 cancelled가 확정된 시각. paused/failed는 재개할 수 있어 종료 시각을 두지 않음
  private OffsetDateTime finishedAt;
}
