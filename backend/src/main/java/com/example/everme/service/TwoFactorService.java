package com.example.everme.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TwoFactorService {
  private record Challenge(String email, byte[] codeHash, Instant expiresAt, int attempts) {}
  private final Map<String, Challenge> challenges = new HashMap<>();
  private final Map<String, Instant> lastSent = new HashMap<>();
  private final SecureRandom random = new SecureRandom();
  private final JavaMailSender mail;
  private final String sender;
  private final byte[] secret = new byte[32];

  public TwoFactorService(JavaMailSender mail, @Value("${spring.mail.username:}") String sender) {
    this.mail = mail;
    this.sender = sender;
    random.nextBytes(secret);
  }

  private byte[] digest(String challenge, String code) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(secret);
      digest.update(challenge.getBytes(StandardCharsets.UTF_8));
      return digest.digest(code.getBytes(StandardCharsets.UTF_8));
    } catch (Exception exception) { throw new IllegalStateException(exception); }
  }

  public synchronized String start(String email) {
    if (sender.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
    Instant now = Instant.now();
    challenges.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
    lastSent.entrySet().removeIf(entry -> !entry.getValue().plusSeconds(60).isAfter(now));
    if (lastSent.containsKey(email)) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "1분 뒤 다시 시도해 주세요.");
    if (challenges.size() >= 10000) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요.");
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    SimpleMailMessage message = new SimpleMailMessage();
    message.setFrom(sender);
    message.setTo(email);
    message.setSubject("[EVERME] 로그인 인증번호");
    message.setText("로그인 인증번호는 " + code + "입니다. 5분 안에 입력해 주세요.");
    try { mail.send(message); }
    catch (MailException exception) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "인증 메일을 보내지 못했습니다.");
    }
    challenges.put(id, new Challenge(email, digest(id, code), now.plusSeconds(300), 0));
    lastSent.put(email, now);
    return id;
  }

  public synchronized String confirm(String id, String code) {
    Challenge entry = id == null ? null : challenges.get(id);
    if (entry == null || !entry.expiresAt().isAfter(Instant.now()) || entry.attempts() >= 5
        || code == null || !code.matches("[0-9]{6}")) {
      challenges.remove(id);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 만료되었거나 유효하지 않습니다.");
    }
    if (!MessageDigest.isEqual(entry.codeHash(), digest(id, code))) {
      challenges.put(id, new Challenge(entry.email(), entry.codeHash(), entry.expiresAt(), entry.attempts() + 1));
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 올바르지 않습니다.");
    }
    challenges.remove(id);
    return entry.email();
  }
}
