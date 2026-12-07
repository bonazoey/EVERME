package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_decision
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileDecision {
    private Long id;

    private String memberEmail;

    // 정보 탐색의 깊이; 0~100 / NULL=미확인
    private BigDecimal researchDepth;

    // 근거 출처 검증; 0~100 / NULL=미확인
    private BigDecimal sourceVerification;

    // 대안 비교의 폭; 0~100 / NULL=미확인
    private BigDecimal alternativeBreadth;

    // 수량·통계 활용; 0~100 / NULL=미확인
    private BigDecimal quantitativeReasoning;

    // 직관 활용; 0~100 / NULL=미확인
    private BigDecimal intuition;

    // 타인 의견 참고; 0~100 / NULL=미확인
    private BigDecimal consultation;

    // 결정 전 숙고 시간; 0~100 / NULL=미확인
    private BigDecimal deliberationTime;

    // 위험 감수; 0~100 / NULL=미확인
    private BigDecimal riskTaking;

    // 손실 회피; 0~100 / NULL=미확인
    private BigDecimal lossAversion;

    // 장기 결과 고려; 0~100 / NULL=미확인
    private BigDecimal longTerm;

    // 되돌릴 수 있는 선택 선호; 0~100 / NULL=미확인
    private BigDecimal reversibility;

    // 작은 실험 후 결정; 0~100 / NULL=미확인
    private BigDecimal smallExperiments;

    // 결정 기준의 사전 명시; 0~100 / NULL=미확인
    private BigDecimal explicitCriteria;

    // 상황에 따른 기준 조정; 0~100 / NULL=미확인
    private BigDecimal contextAdaptation;

    // 새 근거에 따른 결정 수정; 0~100 / NULL=미확인
    private BigDecimal beliefRevision;

    // 충분한 대안에서 탐색 종료; 0~100 / NULL=미확인
    private BigDecimal satisficing;

    // 기본 선택지 유지; 0~100 / NULL=미확인
    private BigDecimal defaultRetention;

    // 기회비용 고려; 0~100 / NULL=미확인
    private BigDecimal opportunityCost;

    // 여러 목표 간 절충; 0~100 / NULL=미확인
    private BigDecimal tradeoffs;

    // 최악의 상황 대비; 0~100 / NULL=미확인
    private BigDecimal contingency;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
