package com.example.everme.service;

import com.example.everme.dao.MemoryDao;

import com.example.everme.dao.MessageDao;

import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.everme.controller.MemberController;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.dao.MemberDao;
import com.example.everme.entity.Member;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

class MemberWithdrawalTest {
    @Test
    void withdrawalRequiresAValidTokenAndUsesItsEmail() {
        JwtService jwt = mock(JwtService.class);
        MemberService members = mock(MemberService.class);
        MemberController controller = new MemberController(members, jwt, mock(com.example.everme.service.EmailVerificationService.class), mock(com.example.everme.service.TwoFactorService.class), mock(com.example.everme.service.GoogleOAuthService.class), new ApiMemberContext(jwt, members), "http://localhost:3000");

        assertEquals(401, assertThrows(ResponseStatusException.class, () -> controller.withdraw(null)).getStatusCode().value());
        when(jwt.getEmail("Bearer invalid")).thenThrow(new JwtException("invalid"));
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> controller.withdraw("Bearer invalid")).getStatusCode().value());
        verifyNoInteractions(members);

        when(jwt.getEmail("Bearer valid")).thenReturn("member@example.com");
        Member active = new Member();
        active.setIsActive(true);
        when(members.getMember("member@example.com")).thenReturn(active);
        when(members.withdraw("member@example.com")).thenReturn(true, false);
        assertEquals(204, controller.withdraw("Bearer valid").getStatusCode().value());
        assertEquals(401, controller.withdraw("Bearer valid").getStatusCode().value());
        verify(members, times(2)).withdraw("member@example.com");
    }

    @Test
    void serviceDeactivatesAccountAndRejectsInactiveLogin() {
        MemberDao dao = mock(MemberDao.class);
        MemberService members = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mock(JavaMailSender.class), "", "http://localhost:3000");
        when(dao.deactivate("member@example.com")).thenReturn(1, 0);
        assertTrue(members.withdraw("member@example.com"));
        assertFalse(members.withdraw("member@example.com"));
        Member request = new Member();
        request.setEmail("member@example.com");
        request.setPassword("password123");
        assertEquals("wrongPassword", members.login(request));
    }
}
