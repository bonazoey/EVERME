package com.example.everme.member.service;

import com.example.everme.member.entity.Member;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class VerifiedSignupTest {
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final MemberService members = mock(MemberService.class);
    private final EmailVerificationService verification = new EmailVerificationService(mail, "sender@example.test", members);

    private String token(Member member) {
        verification.sendCode(member.getEmail());
        ArgumentCaptor<SimpleMailMessage> captured = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(captured.capture());
        Matcher matcher = Pattern.compile("[0-9]{6}").matcher(captured.getValue().getText());
        assertTrue(matcher.find());
        return verification.confirmVerificationCode(member.getEmail(), matcher.group());
    }

    @Test
    void successfulSignupConsumesVerificationTokenOnce() {
        Member member = new Member();
        member.setEmail("owner@example.test");
        String token = token(member);
        verification.signupWithVerifiedEmail(member, token);
        verify(members).signup(member);
        assertThrows(ResponseStatusException.class, () -> verification.signupWithVerifiedEmail(member, token));
        verifyNoMoreInteractions(members);
    }

    @Test
    void failedSignupDoesNotConsumeVerificationToken() {
        Member member = new Member();
        member.setEmail("owner@example.test");
        String token = token(member);
        when(members.signup(member)).thenThrow(new DuplicateKeyException("duplicate")).thenReturn(1);
        assertThrows(DuplicateKeyException.class, () -> verification.signupWithVerifiedEmail(member, token));
        verification.signupWithVerifiedEmail(member, token);
        verify(members, times(2)).signup(member);
    }
}
