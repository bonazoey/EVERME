package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.entity.Member;
import com.example.everme.service.*;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MemberAccountApiTests {
  @Test
  void existingAccountPathsKeepAuthenticationJsonImageAndLogoutContracts() throws Exception {
    ApiMemberContext context = mock(ApiMemberContext.class);
    MemberService members = mock(MemberService.class);
    JwtService jwt = mock(JwtService.class);
    when(context.email(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    when(context.email("Bearer test")).thenReturn("owner@example.com");
    Member owner = new Member();
    owner.setEmail("owner@example.com");
    owner.setName("회원");
    when(members.getMember("owner@example.com")).thenReturn(owner);
    when(members.hasProfileImage("owner@example.com")).thenReturn(true);
    when(members.getSettings("owner@example.com")).thenReturn(Map.of("voice", "marin"));
    byte[] image = new byte[] {1, 2, 3};
    when(members.profileImage("owner@example.com")).thenReturn(Map.of("contentType", "image/png", "image", image));
    UUID current = UUID.randomUUID();
    when(jwt.sessionId("Bearer test")).thenReturn(current);
    var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, jwt,
        mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class),
        context, "http://localhost:3000")).build();
    mvc.perform(get("/api/member")).andExpect(status().isUnauthorized());
    verifyNoInteractions(members);
    mvc.perform(get("/api/member").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("owner@example.com"))
        .andExpect(jsonPath("$.profileImageUrl").value("/api/member/profile-image"));
    mvc.perform(get("/api/member/conversation-settings").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.voice").value("marin"));
    mvc.perform(patch("/api/member/conversation-settings").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"voice\":\"cedar\"}"))
        .andExpect(status().isNoContent());
    verify(members).saveSettings("owner@example.com", "cedar");
    mvc.perform(patch("/api/member/conversation-settings").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    verify(members, times(1)).saveSettings(anyString(), anyString());
    mvc.perform(get("/api/member/profile-image").header("Authorization", "Bearer test").accept(MediaType.IMAGE_PNG))
        .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
        .andExpect(header().string("Cache-Control", "private, no-store")).andExpect(content().bytes(image));
    mvc.perform(delete("/api/member/login-sessions/current").header("Authorization", "Bearer test"))
        .andExpect(status().isNoContent());
    verify(jwt).revoke("owner@example.com", current);
  }
}
