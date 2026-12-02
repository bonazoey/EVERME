package com.example.everme.entity;

import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

import lombok.Data;

@Data
@lombok.NoArgsConstructor
@lombok.AllArgsConstructor
public class Member {
    // 실험 인물 설정과 누적 분석 프로필 버전. 인증 응답에는 노출하지 않는다.
    private String persona;
    private Long profileVersion = 0L;
    // 사용자 이름
    private String name;
    // 사용자 아이디
    private String email;
    // 사용자 비밀번호
    @ToString.Exclude
    private String password;
    // 생년월일
    private LocalDate birthDate;
    // 국적
    private String nationality;
    // 전화번호
    private String phone;
    // 성별
    private String gender;
    // 계정 활성 상태
    private Boolean isActive = true;
    // 가입일자
    private LocalDateTime createdAt;

}
