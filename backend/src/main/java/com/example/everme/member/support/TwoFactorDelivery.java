package com.example.everme.member.support;

// 로그인 2단계 인증 메일 발송 상태: 발송 중·완료·실패
public enum TwoFactorDelivery {
    PENDING,
    SENT,
    FAILED
}
