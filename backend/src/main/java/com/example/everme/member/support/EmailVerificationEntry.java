package com.example.everme.member.support;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// 이메일 하나의 가입 인증 진행 상태를 서버 메모리에 보관한다.
// 인증번호 확인 전에는 codeHash, 확인 후에는 tokenHash를 사용한다.
@Getter
@Setter
@NoArgsConstructor
public final class EmailVerificationEntry {
    private byte[] codeHash;
    private byte[] tokenHash;
    private Instant expiresAt;
    private Instant sentAt;
    private int attempts;
}
