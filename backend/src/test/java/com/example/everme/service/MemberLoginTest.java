package com.example.everme.service;

import org.springframework.mail.javamail.JavaMailSender;

import com.example.everme.dao.MemoryDao;

import com.example.everme.dao.MessageDao;

import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.example.everme.controller.MemberController;
import com.example.everme.dao.MemberDao;
import com.example.everme.dto.member.LoginRequest;
import com.example.everme.dto.member.LoginConfirmRequest;
import com.example.everme.entity.Member;
import java.util.Map;

class MemberLoginTest {
    @Test
    void onlyAnActiveMemberWithTheCorrectPasswordCanLogin() {
        MemberDao dao = mock(MemberDao.class);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mock(JavaMailSender.class), "", "http://localhost:3000");
        Member request = new Member();
        request.setEmail("member@example.com");
        request.setPassword("password123");

        assertEquals("wrongPassword", service.login(request));

        Member stored = new Member();
        stored.setPassword(new BCryptPasswordEncoder().encode("password123"));
        when(dao.selectForLogin(request.getEmail())).thenReturn(stored);
        assertEquals("success", service.login(request));

        request.setPassword("incorrect");
        assertEquals("wrongPassword", service.login(request));

        request.setPassword("password123");
        stored.setIsActive(false);
        assertEquals("withdrawn", service.login(request));
        request.setPassword("incorrect");
        assertEquals("wrongPassword", service.login(request));
    }

    @Test
    void withdrawnLoginReturnsRecoveryCodeWithoutIssuingToken() {
        MemberService service = mock(MemberService.class);
        JwtService jwt = mock(JwtService.class);
        when(service.login(any(Member.class))).thenReturn("withdrawn");
        var response = new MemberController(service, jwt, mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000").login(new LoginRequest());
        assertEquals(403, response.getStatusCode().value());
        assertEquals("ACCOUNT_WITHDRAWN", response.getBody().get("code"));
        verifyNoInteractions(jwt);
    }

    @Test
    void rejectedLoginReturns401WithoutIssuingAToken() {
        MemberService service = mock(MemberService.class);
        JwtService jwt = mock(JwtService.class);
        when(service.login(any(Member.class))).thenReturn("wrongPassword");

        var response = new MemberController(service, jwt, mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000").login(new LoginRequest());

        assertEquals(401, response.getStatusCode().value());
        verifyNoInteractions(jwt);
    }

    @Test
    void successfulLoginReturnsATokenForTheAuthenticatedEmail() {
        MemberService service = mock(MemberService.class);
        JwtService jwt = mock(JwtService.class);
        when(service.login(any(Member.class))).thenReturn("success");
        when(jwt.createToken(any(String.class))).thenReturn("test-token");
        LoginRequest request = new LoginRequest();
        request.setEmail("member@example.com");
        request.setPassword("password123");

        var response = new MemberController(service, jwt, mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000").login(request);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("test-token", response.getBody().get("token"));
        verify(jwt).createToken(request.getEmail());
    }

    @Test
    void twoFactorLoginIssuesTokenOnlyAfterCodeConfirmation() {
        MemberService members = mock(MemberService.class);
        JwtService jwt = mock(JwtService.class);
        TwoFactorService twoFactor = mock(TwoFactorService.class);
        when(members.login(any(Member.class))).thenReturn("success");
        when(members.twoFactorEnabled("member@example.com")).thenReturn(true);
        when(twoFactor.start("member@example.com")).thenReturn("challenge-id");
        MemberController controller = new MemberController(members, jwt, mock(EmailVerificationService.class), twoFactor, mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000");
        LoginRequest request = new LoginRequest(); request.setEmail("member@example.com"); request.setPassword("password123");

        assertEquals("challenge-id", controller.login(request).getBody().get("challenge"));
        verifyNoInteractions(jwt);

        Member member = new Member(); member.setEmail("member@example.com");
        when(twoFactor.confirm("challenge-id", "123456")).thenReturn("member@example.com");
        when(members.getMember("member@example.com")).thenReturn(member);
        when(jwt.createToken(member.getEmail())).thenReturn("signed-token");
        LoginConfirmRequest confirmation = new LoginConfirmRequest();
        confirmation.setChallenge("challenge-id");
        confirmation.setCode("123456");
        assertEquals("signed-token", controller.confirmLogin(confirmation)
                .getBody().get("token"));
    }
}
