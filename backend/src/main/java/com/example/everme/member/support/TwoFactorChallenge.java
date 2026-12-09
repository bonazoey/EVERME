package com.example.everme.member.support;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;

// 로그인 2단계 인증 요청 하나의 회원 이메일·인증번호 해시·만료 시각·틀린 횟수·발송 상태를 서버 메모리에 보관한다.
@Getter
@AllArgsConstructor
public final class TwoFactorChallenge {
    private final String email;
    private final byte[] codeHash;
    private final Instant expiresAt;
    private final int attempts;
    private final TwoFactorDelivery delivery;
}
