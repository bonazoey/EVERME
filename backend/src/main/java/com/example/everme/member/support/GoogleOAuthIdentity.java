package com.example.everme.member.support;

import lombok.AllArgsConstructor;
import lombok.Getter;

// Google이 확인한 사용자 식별자(sub)·이메일·이름을 담는다.
@Getter
@AllArgsConstructor
public final class GoogleOAuthIdentity {
    private final String subject;
    private final String email;
    private final String name;
}
