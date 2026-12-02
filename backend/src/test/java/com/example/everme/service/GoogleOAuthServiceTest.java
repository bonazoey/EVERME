package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.LocalDate;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SocialAccountDao;
import com.example.everme.dto.member.GoogleSignupRequest;
import com.example.everme.entity.Member;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.reactive.function.client.WebClient;

class GoogleOAuthServiceTest {
    @Test
    void newAccountUsesVerifiedGoogleEmailAndStoresSubject() {
        MemberDao members = mock(MemberDao.class);
        SocialAccountDao accounts = mock(SocialAccountDao.class);
        MemberService memberService = mock(MemberService.class);
        GoogleOAuthService service = new GoogleOAuthService(WebClient.builder(), members, accounts, memberService, "id", "secret", "http://localhost:8080/callback");
        var identity = new GoogleOAuthService.Identity("google-id", "google@example.com", "Name");
        var request = new GoogleSignupRequest();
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
        assertThrows(DuplicateKeyException.class, () -> service.signup(identity, new GoogleSignupRequest()));
        verify(accounts, never()).insert(anyString(), anyString(), anyString());
        verifyNoInteractions(memberService);
    }
}
