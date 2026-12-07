package com.example.everme.member.controller;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.member.entity.AuthSessions;
import com.example.everme.member.entity.EvermeSettings;
import com.example.everme.member.entity.Member;
import com.example.everme.member.service.EmailVerificationService;
import com.example.everme.member.service.EvermeSettingsService;
import com.example.everme.member.service.GoogleOAuthService;
import com.example.everme.member.service.JwtService;
import com.example.everme.member.service.MemberService;
import com.example.everme.member.service.TwoFactorService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MemberEntityRequestTest {
    private final MemberService members = mock(MemberService.class);
    private final EvermeSettingsService settingsService = mock(EvermeSettingsService.class);
    private final JwtService jwt = mock(JwtService.class);
    private final ApiMemberContext authentication = mock(ApiMemberContext.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        when(authentication.requireAuthenticatedEmail(any())).thenReturn("owner@example.test");
        mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, settingsService, jwt,
            mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class),
            authentication, "http://localhost:3000")).build();
    }

    @Test
    void settingsUsesAuthenticatedOwnerAndEntityWithoutChangingJsonContract() throws Exception {
        mvc.perform(patch("/api/member/settings").contentType("application/json")
            .content("{\"voice\":\"marin\",\"memberEmail\":\"another@example.test\"}"))
            .andExpect(status().isNoContent());
        ArgumentCaptor<EvermeSettings> captured = ArgumentCaptor.forClass(EvermeSettings.class);
        verify(settingsService).saveSettings(captured.capture());
        assertEquals("owner@example.test", captured.getValue().getMemberEmail());
        assertEquals("marin", captured.getValue().getVoiceCode());
    }

    @Test
    void passwordAndTwoFactorUseMemberEntities() throws Exception {
        mvc.perform(post("/api/member/password").contentType("application/json")
            .content("{\"token\":\"reset-token\",\"newPassword\":\"Secret1234\"}"))
            .andExpect(status().isNoContent());
        ArgumentCaptor<Member> captured = ArgumentCaptor.forClass(Member.class);
        verify(members).resetPassword(eq("reset-token"), captured.capture());
        assertEquals("Secret1234", captured.getValue().getPassword());
        when(members.updateTwoFactor(any(Member.class))).thenReturn(true);
        mvc.perform(patch("/api/member/two-factor").contentType("application/json").content("{\"enabled\":true}"))
            .andExpect(status().isNoContent());
        verify(members).updateTwoFactor(captured.capture());
        assertEquals("owner@example.test", captured.getValue().getEmail());
        assertTrue(captured.getValue().getTwoFactorEnabled());
    }

    @Test
    void sessionRevocationUsesAuthSessionEntity() throws Exception {
        UUID id = UUID.randomUUID();
        when(jwt.revokeSession(any(AuthSessions.class))).thenReturn(true);
        mvc.perform(delete("/api/member/sessions/" + id)).andExpect(status().isNoContent());
        ArgumentCaptor<AuthSessions> captured = ArgumentCaptor.forClass(AuthSessions.class);
        verify(jwt).revokeSession(captured.capture());
        assertEquals("owner@example.test", captured.getValue().getMemberEmail());
        assertEquals(id, captured.getValue().getId());
    }
}
