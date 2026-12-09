package com.example.everme.member.support;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;

// Google OAuth 시도의 state·PKCE 검증값과 만료 시각을 세션에 보관한다.
@Getter
@AllArgsConstructor
public final class GoogleOAuthAttempt {
    private final String state;
    private final String verifier;
    private final Instant expiresAt;
    private final String linkEmail;
}
