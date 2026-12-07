package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_values
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileValues {
    private Long id;

    private String memberEmail;

    // 자율성; 0~100 / NULL=미확인
    private BigDecimal autonomy;

    // 안전·안정; 0~100 / NULL=미확인
    private BigDecimal security;

    // 성취; 0~100 / NULL=미확인
    private BigDecimal achievement;

    // 공정; 0~100 / NULL=미확인
    private BigDecimal fairness;

    // 타인 배려; 0~100 / NULL=미확인
    private BigDecimal care;

    // 가족 유대; 0~100 / NULL=미확인
    private BigDecimal family;

    // 경제적 여유; 0~100 / NULL=미확인
    private BigDecimal financialComfort;

    // 학습·성장; 0~100 / NULL=미확인
    private BigDecimal growth;

    // 전통; 0~100 / NULL=미확인
    private BigDecimal tradition;

    // 사회적 기여; 0~100 / NULL=미확인
    private BigDecimal contribution;

    // 정직; 0~100 / NULL=미확인
    private BigDecimal honesty;

    // 충성·의리; 0~100 / NULL=미확인
    private BigDecimal loyalty;

    // 사생활; 0~100 / NULL=미확인
    private BigDecimal privacy;

    // 건강; 0~100 / NULL=미확인
    private BigDecimal health;

    // 즐거움; 0~100 / NULL=미확인
    private BigDecimal pleasure;

    // 창의성; 0~100 / NULL=미확인
    private BigDecimal creativity;

    // 전문성; 0~100 / NULL=미확인
    private BigDecimal expertise;

    // 사회적 인정; 0~100 / NULL=미확인
    private BigDecimal recognition;

    // 환경 보전; 0~100 / NULL=미확인
    private BigDecimal environment;

    // 종교·영성; 0~100 / NULL=미확인
    private BigDecimal spirituality;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
