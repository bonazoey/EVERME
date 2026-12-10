package com.example.everme.member.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.social_identities
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SocialIdentities {
  // 연결된 회원 이메일. provider와 함께 복합 기본키
  private String memberEmail;

  // google / kakao / naver
  private String provider;

  // 제공자가 발급한 안정적인 사용자 식별자. 제공자 이메일로 대체하지 않는다
  private String providerUserId;

  private OffsetDateTime createdAt;

  // 해당 소셜 계정으로 마지막 로그인한 시각. 이력이 없으면 NULL
  private OffsetDateTime lastLoginAt;
}
