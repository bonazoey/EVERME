package com.example.everme.member.service;

import com.example.everme.member.support.TwoFactorChallenge;
import com.example.everme.member.support.TwoFactorDelivery;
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

// 로그인 2단계 인증번호를 메일로 보내고 확인한다. 인증 상태는 서버 메모리에만 보관한다.
@Service
public class TwoFactorService {
  // 필드
  private final JavaMailSender mail;
  // 발신 메일 주소. 비어 있으면 2단계 인증을 시작하지 않는다.
  private final String sender;
  // 인증 메일을 로그인 응답과 분리해 보내는 발송 스레드(최대 2개, 대기 100건)
  private final ThreadPoolExecutor deliveries = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
      new ArrayBlockingQueue<>(100), task -> {
        Thread thread = new Thread(task, "two-factor-mail");
        thread.setDaemon(true);
        return thread;
      });
  // 인증 요청 ID → 인증 정보
  private final Map<String, TwoFactorChallenge> challenges = new HashMap<>();
  // 회원 이메일 → 마지막 발송 시각. 1분 안의 재발송을 막는다.
  private final Map<String, Instant> lastSent = new HashMap<>();
  private final SecureRandom random = new SecureRandom();
  // 인증번호 해시에 섞는 서버 비밀값. 서버가 재시작되면 새로 만든다.
  private final byte[] secret = new byte[32];

  // 생성자
  public TwoFactorService(JavaMailSender mail, @Value("${spring.mail.username:}") String sender) {
    this.mail = mail;
    this.sender = sender;
    random.nextBytes(secret);
  }

  // 서버 비밀값·인증 요청 ID·인증번호를 함께 해시한다. 다른 요청의 번호로는 통과할 수 없다.
  private byte[] digest(String challenge, String code) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(secret);
      digest.update(challenge.getBytes(StandardCharsets.UTF_8));
      return digest.digest(code.getBytes(StandardCharsets.UTF_8));
    } catch (Exception exception) { throw new IllegalStateException(exception); }
  }

  // 6자리 인증번호를 만들어 메일 발송을 예약하고 인증 요청 ID를 반환한다. 같은 회원은 1분에 한 번만 보낸다.
  public synchronized String createAndSendChallenge(String email) {
    if (sender.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
    Instant now = Instant.now();
    challenges.entrySet().removeIf(entry -> !entry.getValue().getExpiresAt().isAfter(now));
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
    challenges.put(id, new TwoFactorChallenge(email, digest(id, code), now.plusSeconds(300), 0, TwoFactorDelivery.PENDING));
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

  // 메일을 보낸 뒤 발송 결과를 기록하고 유효 시간을 발송 시점부터 5분으로 다시 잡는다.
  // 발송에 실패하면 1분 제한을 풀어 바로 다시 요청할 수 있게 한다.
  private void deliver(String id, SimpleMailMessage message) {
    TwoFactorDelivery delivery = TwoFactorDelivery.SENT;
    try { mail.send(message); }
    catch (MailException exception) { delivery = TwoFactorDelivery.FAILED; }
    synchronized (this) {
      TwoFactorChallenge entry = challenges.get(id);
      if (entry == null) return;
      challenges.put(id, new TwoFactorChallenge(entry.getEmail(), entry.getCodeHash(), Instant.now().plusSeconds(300),
          entry.getAttempts(), delivery));
      if (delivery == TwoFactorDelivery.FAILED) lastSent.remove(entry.getEmail());
    }
  }

  // 서버 종료 시 남은 발송 작업을 중단한다.
  @PreDestroy
  public void close() { deliveries.shutdownNow(); }

  // 인증번호를 확인하고 회원 이메일을 반환한다. 만료됐거나 5회 이상 틀린 요청은 폐기한다.
  public synchronized String verifyChallengeCode(String id, String code) {
    TwoFactorChallenge entry = id == null ? null : challenges.get(id);
    if (entry == null || !entry.getExpiresAt().isAfter(Instant.now()) || entry.getAttempts() >= 5
        || code == null || !code.matches("[0-9]{6}")) {
      challenges.remove(id);
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 만료되었거나 유효하지 않습니다.");
    }
    if (entry.getDelivery() == TwoFactorDelivery.PENDING)
      throw new ResponseStatusException(HttpStatus.CONFLICT, "인증 메일을 발송 중입니다. 잠시 후 다시 시도해 주세요.");
    if (entry.getDelivery() == TwoFactorDelivery.FAILED)
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "인증 메일을 보내지 못했습니다. 처음부터 다시 로그인해 주세요.");
    if (!MessageDigest.isEqual(entry.getCodeHash(), digest(id, code))) {
      challenges.put(id, new TwoFactorChallenge(entry.getEmail(), entry.getCodeHash(), entry.getExpiresAt(),
          entry.getAttempts() + 1, entry.getDelivery()));
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증번호가 올바르지 않습니다.");
    }
    challenges.remove(id);
    return entry.getEmail();
  }
}
