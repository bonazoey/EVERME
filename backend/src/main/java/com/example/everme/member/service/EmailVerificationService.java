package com.example.everme.member.service;

import com.example.everme.member.support.EmailVerificationEntry;
import com.example.everme.member.entity.Member;

import java.security.GeneralSecurityException;
import java.util.Locale;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 회원가입 전 이메일 인증번호 발송·확인과 가입용 인증 증표 발급을 담당한다. 인증 상태는 서버 메모리에만 보관한다.
@Service
public class EmailVerificationService {
    // 상수
    // 동시에 보관하는 인증 요청의 최대 개수
    private static final int MAX_ENTRIES = 10000;

    // 필드
    private final JavaMailSender mailSender;
    // 발신 메일 주소. 비어 있으면 인증번호를 보내지 않는다.
    private final String sender;
    private final MemberService memberService;
    // 이메일 → 인증 진행 상태
    private final Map<String, EmailVerificationEntry> entries = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    // 인증번호·증표 해시에 쓰는 HMAC 키. 서버가 재시작되면 새로 만든다.
    private final byte[] secret = new byte[32];

    // 생성자
    public EmailVerificationService(JavaMailSender mailSender, @Value("${spring.mail.username:}") String sender,
            MemberService memberService) {
        this.mailSender = mailSender;
        this.sender = sender;
        this.memberService = memberService;
        random.nextBytes(secret);
    }

    // 서버 비밀값으로 인증번호·증표의 HMAC-SHA256을 계산한다. 원문은 메모리에 남기지 않는다.
    private byte[] hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // 6자리 인증번호를 메일로 보낸다. 같은 이메일은 1분에 한 번만 보내며 번호는 5분간 유효하다.
    public synchronized void sendCode(String email) {
        email = email.trim();
        Instant now = Instant.now();
        entries.entrySet().removeIf(item -> item.getValue().getExpiresAt().isBefore(now));
        EmailVerificationEntry previous = entries.get(email);
        if (previous != null && previous.getSentAt().plusSeconds(60).isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 요청해 주세요.");
        }
        if (previous == null && entries.size() >= MAX_ENTRIES) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 요청해 주세요.");
        }
        if (sender.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        EmailVerificationEntry entry = new EmailVerificationEntry();
        entry.setCodeHash(hash(code));
        entry.setSentAt(now);
        entry.setExpiresAt(now.plusSeconds(300));
        entries.put(email, entry);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("[EVERME] 이메일 인증번호");
        message.setText("인증번호는 " + code + "입니다. 5분 안에 입력해 주세요.");
        try {
            mailSender.send(message);
        } catch (MailException e) {
            // 발송에 실패한 번호는 남기지 않아 바로 다시 요청할 수 있게 한다.
            entries.remove(email);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일을 보내지 못했습니다.");
        }
    }

    // 인증번호가 맞으면 10분간 유효한 가입용 인증 증표를 발급한다. 5회 이상 틀리면 거절한다.
    public synchronized String confirmVerificationCode(String email, String code) {
        EmailVerificationEntry entry = entries.get(email.trim());
        if (entry == null || entry.getCodeHash() == null || !entry.getExpiresAt().isAfter(Instant.now())
                || entry.getAttempts() >= 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "인증번호가 만료되었거나 유효하지 않습니다.");
        }
        entry.setAttempts(entry.getAttempts() + 1);
        if (!MessageDigest.isEqual(entry.getCodeHash(), hash(code))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "인증번호가 올바르지 않습니다.");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        entry.setCodeHash(null);
        entry.setTokenHash(hash(token));
        entry.setExpiresAt(Instant.now().plusSeconds(600));
        return token;
    }

    // 인증 확인과 가입을 같은 잠금에서 처리하고 가입 성공 후에만 인증 증표를 소모한다.
    public synchronized void signupWithVerifiedEmail(Member member, String token) {
        String email = member.getEmail();
        EmailVerificationEntry entry = email == null ? null : entries.get(email.trim());
        if (entry == null || token == null || entry.getTokenHash() == null || !entry.getExpiresAt().isAfter(Instant.now())
                || !MessageDigest.isEqual(entry.getTokenHash(), hash(token))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "이메일 인증이 필요하거나 만료되었습니다.");
        }
        memberService.signup(member);
        entries.remove(email.trim());
    }
}
