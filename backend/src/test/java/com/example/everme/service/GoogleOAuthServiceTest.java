package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.LocalDate;
import java.time.Instant;
import com.example.everme.dto.member.GoogleOAuthAttempt;
import com.example.everme.dto.member.GoogleOAuthPending;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SocialAccountDao;
import com.example.everme.entity.Member;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.reactive.function.client.WebClient;

class GoogleOAuthServiceTest {
    @Test
    void createsIndependentSecretsAndKeepsTheVerifierOutOfTheAuthorizationUrl() {
        GoogleOAuthService service = new GoogleOAuthService(WebClient.builder(), mock(MemberDao.class),
                mock(SocialAccountDao.class), mock(MemberService.class), "id", "secret", "http://localhost:8080/callback");
        GoogleOAuthAttempt first = service.createAttempt("owner@example.com");
        GoogleOAuthAttempt second = service.createAttempt(null);
        assertEquals(43, first.getState().length());
        assertEquals(43, first.getVerifier().length());
        assertNotEquals(first.getState(), first.getVerifier());
        assertNotEquals(first.getState(), second.getState());
        assertEquals("owner@example.com", first.getLinkEmail());
        String url = service.authorizationUri(first).toString();
        assertTrue(url.contains("state=" + first.getState()));
        assertTrue(url.contains("code_challenge_method=S256"));
        assertFalse(url.contains(first.getVerifier()));
    }

    @Test
    void rejectsExpiredDeniedOrMismatchedOAuthStateAndExpiredPendingIdentity() {
        GoogleOAuthService service = new GoogleOAuthService(WebClient.builder(), mock(MemberDao.class),
                mock(SocialAccountDao.class), mock(MemberService.class), "id", "secret", "http://localhost:8080/callback");
        GoogleOAuthAttempt attempt = service.createAttempt(null);
        assertTrue(service.isValidAttempt(attempt, attempt.getState(), "code", null));
        assertFalse(service.isValidAttempt(attempt, "wrong", "code", null));
        assertFalse(service.isValidAttempt(attempt, attempt.getState(), null, null));
        assertFalse(service.isValidAttempt(attempt, attempt.getState(), "code", "access_denied"));
        assertFalse(service.isValidAttempt(null, attempt.getState(), "code", null));
        assertFalse(service.isValidAttempt(new GoogleOAuthAttempt(attempt.getState(), attempt.getVerifier(),
                Instant.now().minusSeconds(1), null), attempt.getState(), "code", null));
        var identity = new GoogleOAuthService.Identity("subject", "owner@example.com", "이름");
        GoogleOAuthPending pending = service.createPending(identity);
        assertSame(pending, service.activePending(pending));
        assertNull(service.activePending(null));
        assertNull(service.activePending(new GoogleOAuthPending(identity, Instant.now().minusSeconds(1))));
    }

    @Test
    void newAccountUsesVerifiedGoogleEmailAndStoresSubject() {
        MemberDao members = mock(MemberDao.class);
        SocialAccountDao accounts = mock(SocialAccountDao.class);
        MemberService memberService = mock(MemberService.class);
        GoogleOAuthService service = new GoogleOAuthService(WebClient.builder(), members, accounts, memberService, "id", "secret", "http://localhost:8080/callback");
        var identity = new GoogleOAuthService.Identity("google-id", "google@example.com", "Name");
        var request = new Member();
        request.setEmail("untrusted@example.com");
        request.setName("Name"); request.setBirthDate(LocalDate.of(1990, 1, 1)); request.setNationality("대한민국");
        request.setPhone("01012345678"); request.setGender("male");
        service.signup(identity, request);
        ArgumentCaptor<Member> member = ArgumentCaptor.forClass(Member.class);
        verify(memberService).signup(member.capture());
        assertEquals("google@example.com", member.getValue().getEmail());
        verify(accounts).insert("google", "google-id", "google@example.com");
    }

    @Test
    void existingEmailCannotBeLinkedThroughSignup() {
        MemberDao members = mock(MemberDao.class);
        SocialAccountDao accounts = mock(SocialAccountDao.class);
        MemberService memberService = mock(MemberService.class);
        GoogleOAuthService service = new GoogleOAuthService(WebClient.builder(), members, accounts, memberService, "id", "secret", "http://localhost:8080/callback");
        var identity = new GoogleOAuthService.Identity("google-id", "existing@example.com", "Name");
        when(members.selectForLogin("existing@example.com")).thenReturn(new Member());
        assertThrows(DuplicateKeyException.class, () -> service.signup(identity, new Member()));
        verify(accounts, never()).insert(anyString(), anyString(), anyString());
        verifyNoInteractions(memberService);
    }
}
