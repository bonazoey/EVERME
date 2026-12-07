package com.example.everme.member.dto;

import com.example.everme.member.service.GoogleOAuthService.Identity;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;

// Google 인증 후 로그인 결과 교환 또는 회원가입을 기다리는 신원을 세션에 보관한다.
@Getter
@AllArgsConstructor
public final class GoogleOAuthPending {
    private final Identity identity;
    private final Instant expiresAt;
}
