package com.example.everme.member.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TwoFactorService {
  private enum Delivery { PENDING, SENT, FAILED }
  private record Challenge(String email, byte[] codeHash, Instant expiresAt, int attempts, Delivery delivery) {}
  private final ThreadPoolExecutor deliveries = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
      new ArrayBlockingQueue<>(100), task -> {
        Thread thread = new Thread(task, "two-factor-mail");
        thread.setDaemon(true);
        return thread;
      });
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

  public synchronized String createAndSendChallenge(String email) {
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
    challenges.put(id, new Challenge(email, digest(id, code), now.plusSeconds(300), 0, Delivery.PENDING));
    lastSent.put(email, now);
    // SMTP 통신은 인증 화면 응답과 다른 사용자의 인증번호 확인을 막지 않는다.
    try { deliveries.execute(() -> deliver(id, message)); }
    catch (RejectedExecutionException exception) {
      challenges.remove(id);
      lastSent.remove(email);
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "잠시 후 다시 시도해 주세요.");
    }
    return id;
  }

  private void deliver(String id, SimpleMailMessage message) {
    Delivery delivery = Delivery.SENT;
    try { mail.send(message); }
    catch (MailException exception) { delivery = Delivery.FAILED; }
    synchronized (this) {
      Challenge entry = challenges.get(id);
      if (entry == null) return;
      challenges.put(id, new Challenge(entry.email(), entry.codeHash(), Instant.now().plusSeconds(300),
          entry.attempts(), delivery));
      if (delivery == Delivery.FAILED) lastSent.remove(entry.email());
    }
  }

  @PreDestroy
  public void close() { deliveries.shutdownNow(); }

  public synchronized String verifyChallengeCode(String id, String code) {
    Challenge entry = id == null ? null : challenges.get(id);
    if (entry == null || !entry.expiresAt().isAfter(Instant.now()) || entry.attempts() >= 5
        || code == null || !code.matches("[0-9]{6}")) {
      challenges.remove(id);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 만료되었거나 유효하지 않습니다.");
    }
    if (entry.delivery() == Delivery.PENDING)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "인증 메일을 발송 중입니다. 잠시 후 다시 시도해 주세요.");
    if (entry.delivery() == Delivery.FAILED)
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "인증 메일을 보내지 못했습니다. 처음부터 다시 로그인해 주세요.");
    if (!MessageDigest.isEqual(entry.codeHash(), digest(id, code))) {
      challenges.put(id, new Challenge(entry.email(), entry.codeHash(), entry.expiresAt(), entry.attempts() + 1, entry.delivery()));
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 올바르지 않습니다.");
    }
    challenges.remove(id);
    return entry.email();
  }
}
