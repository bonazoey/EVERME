package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

class EmailVerificationServiceTest {
    @Test
    void onlyVerifiedEmailCanSignUpAndTokenIsSingleUse() {
        JavaMailSender mail = mock(JavaMailSender.class);
        EmailVerificationService service = new EmailVerificationService(mail, "sender@gmail.com");
        service.sendCode("user@example.com");
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(captor.capture());
        String code = captor.getValue().getText().replaceAll(".*인증번호는 ([0-9]{6}).*", "$1");
        String wrongCode = code.equals("000000") ? "000001" : "000000";
        assertThrows(ResponseStatusException.class, () -> service.confirm("user@example.com", wrongCode));
        String token = service.confirm("user@example.com", code);
        assertThrows(ResponseStatusException.class, () -> service.signupVerified("other@example.com", token, () -> fail()));
        service.signupVerified("user@example.com", token, () -> {});
        assertThrows(ResponseStatusException.class, () -> service.signupVerified("user@example.com", token, () -> fail()));
    }

    @Test
    void resendIsRateLimitedAndFailedSignupCanBeRetried() {
        JavaMailSender mail = mock(JavaMailSender.class);
        EmailVerificationService service = new EmailVerificationService(mail, "sender@gmail.com");
        service.sendCode("user@example.com");
        assertEquals(429, assertThrows(ResponseStatusException.class, () -> service.sendCode("user@example.com")).getStatusCode().value());
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(captor.capture());
        String code = captor.getValue().getText().replaceAll(".*인증번호는 ([0-9]{6}).*", "$1");
        String token = service.confirm("user@example.com", code);
        assertThrows(IllegalStateException.class, () -> service.signupVerified("user@example.com", token, () -> { throw new IllegalStateException(); }));
        service.signupVerified("user@example.com", token, () -> {});
    }
}
