package com.example.everme.service;

import com.example.everme.dao.MemoryDao;

import com.example.everme.dao.MessageDao;

import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;
import com.example.everme.entity.Member;
import com.example.everme.dao.MemberDao;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class PasswordResetServiceTest {
    @Test
    void resetLinkIsSingleUseAndDoesNotExposeAccountExistence() {
        MemberDao dao = mock(MemberDao.class);
        JavaMailSender mail = mock(JavaMailSender.class);
        when(dao.selectById("member@example.com")).thenReturn(new Member());
        when(dao.updatePassword(eq("member@example.com"), anyString())).thenReturn(1);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mail, "sender@gmail.com", "https://example.com");
        service.requestPasswordReset("unknown@example.com");
        verifyNoInteractions(mail);
        service.requestPasswordReset("member@example.com");
        service.requestPasswordReset("member@example.com");
        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, times(1)).send(message.capture());
        String token = message.getValue().getText().split("/reset-password/new#")[1].split("\\s")[0];
        service.resetPassword(token, "password123");
        ArgumentCaptor<String> encoded = ArgumentCaptor.forClass(String.class);
        verify(dao).updatePassword(eq("member@example.com"), encoded.capture());
        assertTrue(new BCryptPasswordEncoder().matches("password123", encoded.getValue()));
        assertThrows(ResponseStatusException.class, () -> service.resetPassword(token, "password456"));
        assertThrows(ResponseStatusException.class, () -> service.resetPassword("invalid", "password456"));
    }
}
