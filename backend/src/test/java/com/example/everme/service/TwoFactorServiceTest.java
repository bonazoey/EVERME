package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

class TwoFactorServiceTest {
  @Test
  void slowMailDoesNotBlockChallengeOrOtherUsers() throws Exception {
    JavaMailSender mail = mock(JavaMailSender.class);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(call -> {
      entered.countDown();
      release.await(5, TimeUnit.SECONDS);
      return null;
    }).when(mail).send(any(SimpleMailMessage.class));
    TwoFactorService service = new TwoFactorService(mail, "sender@example.com");
    try {
      String id = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> service.start("one@example.com"));
      assertTrue(entered.await(1, TimeUnit.SECONDS));
      assertTimeoutPreemptively(Duration.ofSeconds(1), () -> service.start("two@example.com"));
      assertEquals(HttpStatus.CONFLICT,
          assertThrows(ResponseStatusException.class, () -> service.confirm(id, "123456")).getStatusCode());
    } finally {
      release.countDown();
      service.close();
    }
  }

  @Test
  void deliveredCodeIsRequiredAndConsumedOnlyOnce() {
    JavaMailSender mail = mock(JavaMailSender.class);
    TwoFactorService service = new TwoFactorService(mail, "sender@example.com");
    try {
      String id = service.start("one@example.com");
      var captured = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
      verify(mail, timeout(1000)).send(captured.capture());
      String code = captured.getValue().getText().replaceAll(".*인증번호는 ([0-9]{6}).*", "$1");
      assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
        while (true) {
          try { assertEquals("one@example.com", service.confirm(id, code)); break; }
          catch (ResponseStatusException exception) {
            if (exception.getStatusCode() != HttpStatus.CONFLICT) throw exception;
            Thread.sleep(10);
          }
        }
      });
      assertEquals(HttpStatus.UNAUTHORIZED,
          assertThrows(ResponseStatusException.class, () -> service.confirm(id, code)).getStatusCode());
    } finally { service.close(); }
  }

  @Test
  void failedDeliveryAllowsRetryAndCannotAuthenticate() {
    JavaMailSender mail = mock(JavaMailSender.class);
    doThrow(new MailSendException("unavailable")).when(mail).send(any(SimpleMailMessage.class));
    TwoFactorService service = new TwoFactorService(mail, "sender@example.com");
    try {
      String id = service.start("one@example.com");
      assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
        while (true) {
          var error = assertThrows(ResponseStatusException.class, () -> service.confirm(id, "123456"));
          if (error.getStatusCode() == HttpStatus.SERVICE_UNAVAILABLE) break;
          assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
          Thread.sleep(10);
        }
      });
      assertNotNull(service.start("one@example.com"));
    } finally { service.close(); }
  }
}
