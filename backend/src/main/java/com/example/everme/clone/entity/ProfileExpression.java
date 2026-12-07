package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_expression
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileExpression {
    private Long id;

    private String memberEmail;

    // 격식; 0~100 / NULL=미확인
    private BigDecimal formality;

    // 직설성; 0~100 / NULL=미확인
    private BigDecimal directness;

    // 단정성; 0~100 / NULL=미확인
    private BigDecimal certainty;

    // 문장 길이; 0~100 / NULL=미확인
    private BigDecimal sentenceLength;

    // 설명 상세도; 0~100 / NULL=미확인
    private BigDecimal detail;

    // 핵심 선제시; 0~100 / NULL=미확인
    private BigDecimal pointFirst;

    // 예시 사용; 0~100 / NULL=미확인
    private BigDecimal examples;

    // 비유 사용; 0~100 / NULL=미확인
    private BigDecimal metaphors;

    // 유머 사용; 0~100 / NULL=미확인
    private BigDecimal humor;

    // 반어·풍자 사용; 0~100 / NULL=미확인
    private BigDecimal irony;

    // 감정어 사용; 0~100 / NULL=미확인
    private BigDecimal emotionWords;

    // 강조 표현; 0~100 / NULL=미확인
    private BigDecimal emphasis;

    // 완곡 표현; 0~100 / NULL=미확인
    private BigDecimal hedging;

    // 질문 사용; 0~100 / NULL=미확인
    private BigDecimal questions;

    // 되묻기·요약 확인; 0~100 / NULL=미확인
    private BigDecimal clarification;

    // 전문용어 사용; 0~100 / NULL=미확인
    private BigDecimal terminology;

    // 구어·속어 사용; 0~100 / NULL=미확인
    private BigDecimal slang;

    // 이모지 사용; 0~100 / NULL=미확인
    private BigDecimal emoji;

    // 목록·구조화 사용; 0~100 / NULL=미확인
    private BigDecimal structure;

    // 개인 경험 인용; 0~100 / NULL=미확인
    private BigDecimal personalExamples;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
