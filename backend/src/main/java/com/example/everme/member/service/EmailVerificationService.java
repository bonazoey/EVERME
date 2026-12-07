package com.example.everme.member.service;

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

@Service
public class EmailVerificationService {
    private static final int MAX_ENTRIES = 10000;
    private final Map<String, Entry> entries = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final byte[] secret = new byte[32];
    private final JavaMailSender mailSender;
    private final String sender;
    private final MemberService memberService;

    private static class Entry {
        byte[] codeHash;
        byte[] tokenHash;
        Instant expiresAt;
        Instant sentAt;
        int attempts;
    }

    public EmailVerificationService(JavaMailSender mailSender, @Value("${spring.mail.username:}") String sender,
            MemberService memberService) {
        this.mailSender = mailSender;
        this.sender = sender;
        this.memberService = memberService;
        random.nextBytes(secret);
    }

    private byte[] hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public synchronized void sendCode(String email) {
        email = email.trim();
        Instant now = Instant.now();
        entries.entrySet().removeIf(item -> item.getValue().expiresAt.isBefore(now));
        Entry previous = entries.get(email);
        if (previous != null && previous.sentAt.plusSeconds(60).isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 요청해 주세요.");
        }
        if (previous == null && entries.size() >= MAX_ENTRIES) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 요청해 주세요.");
        }
        if (sender.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        Entry entry = new Entry();
        entry.codeHash = hash(code);
        entry.sentAt = now;
        entry.expiresAt = now.plusSeconds(300);
        entries.put(email, entry);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("[EVERME] 이메일 인증번호");
        message.setText("인증번호는 " + code + "입니다. 5분 안에 입력해 주세요.");
        try {
            mailSender.send(message);
        } catch (MailException e) {
            entries.remove(email);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일을 보내지 못했습니다.");
        }
    }

    public synchronized String confirmVerificationCode(String email, String code) {
        Entry entry = entries.get(email.trim());
        if (entry == null || entry.codeHash == null || !entry.expiresAt.isAfter(Instant.now()) || entry.attempts >= 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "인증번호가 만료되었거나 유효하지 않습니다.");
        }
        entry.attempts++;
        if (!MessageDigest.isEqual(entry.codeHash, hash(code))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "인증번호가 올바르지 않습니다.");
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        entry.codeHash = null;
        entry.tokenHash = hash(token);
        entry.expiresAt = Instant.now().plusSeconds(600);
        return token;
    }

    // 인증 확인과 가입을 같은 잠금에서 처리하고 가입 성공 후에만 인증 증표를 소모한다.
    public synchronized void signupWithVerifiedEmail(Member member, String token) {
        String email = member.getEmail();
        Entry entry = email == null ? null : entries.get(email.trim());
        if (entry == null || token == null || entry.tokenHash == null || !entry.expiresAt.isAfter(Instant.now())
                || !MessageDigest.isEqual(entry.tokenHash, hash(token))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "이메일 인증이 필요하거나 만료되었습니다.");
        }
        memberService.signup(member);
        entries.remove(email.trim());
    }
}
