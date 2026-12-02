package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

class TwoFactorServiceTests {
  @Test
  void sendsCodeAndConsumesChallengeOnlyAfterSuccessfulConfirmation() {
    JavaMailSender mail = mock(JavaMailSender.class);
    TwoFactorService service = new TwoFactorService(mail, "sender@example.com");
    String challenge = service.start("member@example.com");
    ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mail).send(sent.capture());
    assertArrayEquals(new String[] {"member@example.com"}, sent.getValue().getTo());
    Matcher code = Pattern.compile("[0-9]{6}").matcher(sent.getValue().getText());
    assertTrue(code.find());

    assertThrows(ResponseStatusException.class, () -> service.confirm(challenge, "999999".equals(code.group()) ? "000000" : "999999"));
    assertEquals("member@example.com", service.confirm(challenge, code.group()));
    assertThrows(ResponseStatusException.class, () -> service.confirm(challenge, code.group()));
  }
}
