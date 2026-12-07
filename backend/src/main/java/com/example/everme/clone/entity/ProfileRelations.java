package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// profile_relations
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileRelations {
    private Long id;

    private String memberEmail;

    // 사회적 교류 지향; 0~100 / NULL=미확인
    private BigDecimal socialOrientation;

    // 낯선 사람에게 먼저 접근; 0~100 / NULL=미확인
    private BigDecimal strangerApproach;

    // 관계 유지 연락 주도; 0~100 / NULL=미확인
    private BigDecimal contactInitiation;

    // 개인적 정보 공개; 0~100 / NULL=미확인
    private BigDecimal selfDisclosure;

    // 친밀감 형성 속도; 0~100 / NULL=미확인
    private BigDecimal intimacySpeed;

    // 관계에서 필요한 개인 공간; 0~100 / NULL=미확인
    private BigDecimal personalSpace;

    // 상대의 경계 존중; 0~100 / NULL=미확인
    private BigDecimal respectBoundaries;

    // 자신의 경계 명시; 0~100 / NULL=미확인
    private BigDecimal assertBoundaries;

    // 도움 요청; 0~100 / NULL=미확인
    private BigDecimal askHelp;

    // 도움 제공; 0~100 / NULL=미확인
    private BigDecimal giveHelp;

    // 협업 역할 조율; 0~100 / NULL=미확인
    private BigDecimal roleCoordination;

    // 집단에서의 주도권 행사; 0~100 / NULL=미확인
    private BigDecimal leadership;

    // 타인 신뢰 형성 속도; 0~100 / NULL=미확인
    private BigDecimal trustSpeed;

    // 갈등 상황 직접 대면; 0~100 / NULL=미확인
    private BigDecimal conflictFacing;

    // 갈등에서 타협안 탐색; 0~100 / NULL=미확인
    private BigDecimal compromise;

    // 갈등에서 자기 입장 관철; 0~100 / NULL=미확인
    private BigDecimal assertPosition;

    // 잘못 인정·사과; 0~100 / NULL=미확인
    private BigDecimal apology;

    // 관계 회복 시도; 0~100 / NULL=미확인
    private BigDecimal repair;

    // 상대 관점 확인; 0~100 / NULL=미확인
    private BigDecimal perspectiveCheck;

    // 관계의 상호성 기대; 0~100 / NULL=미확인
    private BigDecimal reciprocity;

    // weight / sourceIds / reason
    private Map<String, Object> metadata;
}
