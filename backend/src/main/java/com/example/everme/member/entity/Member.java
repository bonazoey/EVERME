package com.example.everme.member.entity;

import lombok.ToString;
import lombok.AllArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Member {
    // 회원 기본 정보와 주요 기록을 담는 JSON 문자열. 인증 응답에는 노출하지 않는다.
    private String information;
    // 누적 분석 프로필 버전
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
    private Boolean twoFactorEnabled;
    // 가입일자
    private LocalDateTime createdAt;

}
