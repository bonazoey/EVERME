package com.example.everme.service;

import com.example.everme.dao.MemoryDao;

import com.example.everme.dao.MessageDao;

import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.everme.dao.MemberDao;
import com.example.everme.entity.Member;
import com.example.everme.controller.MemberController;
import com.example.everme.dto.member.PasswordResetRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

class AccountRecoveryTest {
    @Test
    void recoveryRequestReportsWhenAccountIsNotWithdrawn() {
        MemberService service = mock(MemberService.class);
        MemberController controller = new MemberController(service, mock(JwtService.class), mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000");
        PasswordResetRequest request = new PasswordResetRequest();
        request.setEmail("active@example.com");
        var response = controller.requestAccountRecovery(request);
        assertEquals(400, response.getStatusCode().value());
        assertEquals("ACCOUNT_NOT_WITHDRAWN", ((java.util.Map<?, ?>) response.getBody()).get("code"));
        when(service.requestAccountRecovery("active@example.com")).thenReturn(true);
        assertEquals(202, controller.requestAccountRecovery(request).getStatusCode().value());
    }

    @Test
    void sendsOnlyToWithdrawnAccountsAndRecoveryTokenIsSingleUse() {
        MemberDao dao = mock(MemberDao.class);
        JavaMailSender mail = mock(JavaMailSender.class);
        Member inactive = new Member();
        inactive.setIsActive(false);
        when(dao.selectForLogin("inactive@example.com")).thenReturn(inactive);
        when(dao.selectForLogin("active@example.com")).thenReturn(new Member());
        when(dao.reactivate("inactive@example.com")).thenReturn(1);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mail, "sender@gmail.com", "https://example.com");

        assertFalse(service.requestAccountRecovery("missing@example.com"));
        assertFalse(service.requestAccountRecovery("active@example.com"));
        verifyNoInteractions(mail);
        assertTrue(service.requestAccountRecovery("inactive@example.com"));
        assertTrue(service.requestAccountRecovery("inactive@example.com"));
        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, times(1)).send(message.capture());
        String token = message.getValue().getText().split("/recover-account/confirm#")[1].split("\\s")[0];
        assertThrows(ResponseStatusException.class, () -> service.recoverAccount("invalid"));
        verify(dao, never()).reactivate(anyString());
        service.recoverAccount(token);
        verify(dao).reactivate("inactive@example.com");
        assertThrows(ResponseStatusException.class, () -> service.recoverAccount(token));
    }

    @Test
    void resetAndRecoveryTokensCannotBeInterchanged() {
        MemberDao dao = mock(MemberDao.class);
        JavaMailSender mail = mock(JavaMailSender.class);
        Member inactive = new Member(); inactive.setIsActive(false);
        when(dao.selectForLogin("inactive@example.com")).thenReturn(inactive);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mail, "sender@gmail.com", "https://example.com");
        service.requestAccountRecovery("inactive@example.com");
        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(message.capture());
        String token = message.getValue().getText().split("/recover-account/confirm#")[1].split("\\s")[0];
        assertThrows(ResponseStatusException.class, () -> service.resetPassword(token, "password123"));
    }
}
