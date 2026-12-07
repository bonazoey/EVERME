package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_habits
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileHabits {
    private Long id;

    private String memberEmail;

    // 기상 시각 규칙성; 0~100 / NULL=미확인
    private BigDecimal wakeRegularity;

    // 취침 시각 규칙성; 0~100 / NULL=미확인
    private BigDecimal sleepRegularity;

    // 식사 시각 규칙성; 0~100 / NULL=미확인
    private BigDecimal mealRegularity;

    // 운동 실천; 0~100 / NULL=미확인
    private BigDecimal exercise;

    // 건강 상태 점검; 0~100 / NULL=미확인
    private BigDecimal healthChecks;

    // 계획 기록; 0~100 / NULL=미확인
    private BigDecimal planRecording;

    // 계획 이행; 0~100 / NULL=미확인
    private BigDecimal planExecution;

    // 마감 준수; 0~100 / NULL=미확인
    private BigDecimal deadline;

    // 약속 시간 준수; 0~100 / NULL=미확인
    private BigDecimal punctuality;

    // 물리적 정리; 0~100 / NULL=미확인
    private BigDecimal physicalOrder;

    // 디지털 자료 정리; 0~100 / NULL=미확인
    private BigDecimal digitalOrder;

    // 지출 기록; 0~100 / NULL=미확인
    private BigDecimal expenseTracking;

    // 예산 준수; 0~100 / NULL=미확인
    private BigDecimal budgetAdherence;

    // 저축 실행; 0~100 / NULL=미확인
    private BigDecimal saving;

    // 꾸준한 학습; 0~100 / NULL=미확인
    private BigDecimal learning;

    // 독서 실행; 0~100 / NULL=미확인
    private BigDecimal reading;

    // 할 일 미루기; 0~100 / NULL=미확인
    private BigDecimal procrastination;

    // 동시 작업; 0~100 / NULL=미확인
    private BigDecimal multitasking;

    // 휴식 확보; 0~100 / NULL=미확인
    private BigDecimal rest;

    // 완료 후 검토; 0~100 / NULL=미확인
    private BigDecimal review;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
