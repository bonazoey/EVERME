package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_interests
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileInterests {
    private Long id;

    private String memberEmail;

    // 기술·디지털; 0~100 / NULL=미확인
    private BigDecimal technology;

    // 과학; 0~100 / NULL=미확인
    private BigDecimal science;

    // 역사; 0~100 / NULL=미확인
    private BigDecimal history;

    // 철학; 0~100 / NULL=미확인
    private BigDecimal philosophy;

    // 사회·정치; 0~100 / NULL=미확인
    private BigDecimal society;

    // 경제·투자; 0~100 / NULL=미확인
    private BigDecimal finance;

    // 문학; 0~100 / NULL=미확인
    private BigDecimal literature;

    // 시각예술; 0~100 / NULL=미확인
    private BigDecimal visualArt;

    // 음악; 0~100 / NULL=미확인
    private BigDecimal music;

    // 영화·공연; 0~100 / NULL=미확인
    private BigDecimal filmPerformance;

    // 게임; 0~100 / NULL=미확인
    private BigDecimal gaming;

    // 운동·스포츠; 0~100 / NULL=미확인
    private BigDecimal sports;

    // 여행; 0~100 / NULL=미확인
    private BigDecimal travel;

    // 자연·야외활동; 0~100 / NULL=미확인
    private BigDecimal outdoors;

    // 요리·음식; 0~100 / NULL=미확인
    private BigDecimal cookingFood;

    // 패션·미용; 0~100 / NULL=미확인
    private BigDecimal fashion;

    // 만들기·수공예; 0~100 / NULL=미확인
    private BigDecimal craft;

    // 동물·반려생활; 0~100 / NULL=미확인
    private BigDecimal animals;

    // 사교 모임; 0~100 / NULL=미확인
    private BigDecimal socialGatherings;

    // 수집; 0~100 / NULL=미확인
    private BigDecimal collecting;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
