package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_emotion
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileEmotion {
    private Long id;

    private String memberEmail;

    // 불확실한 상황에서의 불안; 0~100 / NULL=미확인
    private BigDecimal uncertaintyAnxiety;

    // 위협·위험에 대한 두려움; 0~100 / NULL=미확인
    private BigDecimal threatFear;

    // 목표가 막혔을 때의 좌절 반응; 0~100 / NULL=미확인
    private BigDecimal blockedFrustration;

    // 부당한 대우에 대한 분노 반응; 0~100 / NULL=미확인
    private BigDecimal injusticeAnger;

    // 상실 상황에서의 슬픔 반응; 0~100 / NULL=미확인
    private BigDecimal lossSadness;

    // 긍정적 사건에 대한 기쁨 반응; 0~100 / NULL=미확인
    private BigDecimal positiveJoy;

    // 결과를 기다릴 때의 기대·흥분; 0~100 / NULL=미확인
    private BigDecimal anticipation;

    // 공개적인 실수에 대한 당혹감; 0~100 / NULL=미확인
    private BigDecimal publicEmbarrassment;

    // 타인의 평가에 대한 정서적 민감성; 0~100 / NULL=미확인
    private BigDecimal evaluationSensitivity;

    // 타인의 감정에 영향받는 정도; 0~100 / NULL=미확인
    private BigDecimal emotionalContagion;

    // 감정의 지속 시간; 0~100 / NULL=미확인
    private BigDecimal emotionDuration;

    // 감정 변화의 폭; 0~100 / NULL=미확인
    private BigDecimal moodAmplitude;

    // 스트레스 후 회복 속도; 0~100 / NULL=미확인
    private BigDecimal recoverySpeed;

    // 반복되는 단조로움에 대한 지루함; 0~100 / NULL=미확인
    private BigDecimal monotonyBoredom;

    // 낯선 경험에서의 자극 추구; 0~100 / NULL=미확인
    private BigDecimal noveltyStimulation;

    // 소음에 대한 민감성; 0~100 / NULL=미확인
    private BigDecimal noiseSensitivity;

    // 빛·시각적 복잡성에 대한 민감성; 0~100 / NULL=미확인
    private BigDecimal visualSensitivity;

    // 냄새에 대한 민감성; 0~100 / NULL=미확인
    private BigDecimal smellSensitivity;

    // 신체 접촉·촉감에 대한 민감성; 0~100 / NULL=미확인
    private BigDecimal touchSensitivity;

    // 군중·밀집 환경에서의 과부하; 0~100 / NULL=미확인
    private BigDecimal crowdingOverload;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
