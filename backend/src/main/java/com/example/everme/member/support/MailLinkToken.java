package com.example.everme.member.support;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Getter;

// 비밀번호 재설정·계정 복구 메일 링크 하나의 대상 이메일·만료 시각·발송 시각을 서버 메모리에 보관한다.
@Getter
@AllArgsConstructor
public final class MailLinkToken {
    private final String email;
    private final Instant expiresAt;
    private final Instant sentAt;
}
