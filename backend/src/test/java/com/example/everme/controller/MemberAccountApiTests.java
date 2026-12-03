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
  void profileDtoIsConvertedToMemberWithoutAcceptingAccountControlFields() throws Exception {
    ApiMemberContext context = mock(ApiMemberContext.class);
    MemberService members = mock(MemberService.class);
    when(context.email("Bearer test")).thenReturn("owner@example.com");
    when(members.updateProfile(org.mockito.ArgumentMatchers.any(Member.class))).thenReturn(true);
    Member owner = new Member(); owner.setEmail("owner@example.com");
    when(members.getMember("owner@example.com")).thenReturn(owner);
    var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, mock(JwtService.class),
        mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class),
        context, "http://localhost:3000")).build();
    mvc.perform(patch("/member").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"새 이름","birthDate":"1990-01-01","nationality":"대한민국",
             "phone":"01012345678","gender":"female","email":"other@example.com",
             "password":"injected","isActive":false,"persona":"injected","profileVersion":999}
            """))
        .andExpect(status().isOk());
    var captured = org.mockito.ArgumentCaptor.forClass(Member.class);
    verify(members).updateProfile(captured.capture());
    Member saved = captured.getValue();
    org.junit.jupiter.api.Assertions.assertEquals("owner@example.com", saved.getEmail());
    org.junit.jupiter.api.Assertions.assertEquals("새 이름", saved.getName());
    org.junit.jupiter.api.Assertions.assertEquals(java.time.LocalDate.of(1990, 1, 1), saved.getBirthDate());
    org.junit.jupiter.api.Assertions.assertEquals("대한민국", saved.getNationality());
    org.junit.jupiter.api.Assertions.assertEquals("01012345678", saved.getPhone());
    org.junit.jupiter.api.Assertions.assertEquals("female", saved.getGender());
    org.junit.jupiter.api.Assertions.assertNull(saved.getPassword());
    org.junit.jupiter.api.Assertions.assertNull(saved.getPersona());
    org.junit.jupiter.api.Assertions.assertTrue(saved.getIsActive());
    org.junit.jupiter.api.Assertions.assertEquals(0L, saved.getProfileVersion());
  }

  @Test
  void typedSecurityBodiesKeepJsonFieldsAndUseTheAuthenticatedMember() throws Exception {
    ApiMemberContext context = mock(ApiMemberContext.class);
    MemberService members = mock(MemberService.class);
    GoogleOAuthService google = mock(GoogleOAuthService.class);
    TwoFactorService twoFactor = mock(TwoFactorService.class);
    JwtService jwt = mock(JwtService.class);
    when(context.email("Bearer test")).thenReturn("owner@example.com");
    when(members.updateTwoFactor("owner@example.com", false)).thenReturn(true);
    when(members.login(org.mockito.ArgumentMatchers.any(Member.class))).thenReturn("success");
    var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, jwt,
        mock(EmailVerificationService.class), twoFactor, google, context, "http://localhost:3000")).build();
    mvc.perform(patch("/member/two-factor").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false,\"email\":\"other@example.com\"}"))
        .andExpect(status().isNoContent());
    mvc.perform(patch("/member/two-factor").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    verify(members).updateTwoFactor("owner@example.com", false);
    mvc.perform(post("/member/oauth/google/connection/delete").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"secret\",\"email\":\"other@example.com\"}"))
        .andExpect(status().isNoContent());
    verify(members).login(org.mockito.ArgumentMatchers.argThat(member ->
        "owner@example.com".equals(member.getEmail()) && "secret".equals(member.getPassword())));
    verify(google).unlink("owner@example.com");
    Member member = new Member(); member.setEmail("owner@example.com");
    when(twoFactor.confirm("challenge-id", "123456")).thenReturn("owner@example.com");
    when(members.getMember("owner@example.com")).thenReturn(member);
    when(jwt.createToken(member.getEmail())).thenReturn("token");
    mvc.perform(post("/member/login/confirm").contentType(MediaType.APPLICATION_JSON)
        .content("{\"challenge\":\"challenge-id\",\"code\":\"123456\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.token").value("token"));
  }

  @Test
  void sharedUploadDtoKeepsTheFileMultipartFieldAndRejectsMissingFiles() throws Exception {
    ApiMemberContext context = mock(ApiMemberContext.class);
    MemberService members = mock(MemberService.class);
    when(context.email("Bearer test")).thenReturn("owner@example.com");
    var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, mock(JwtService.class),
        mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class),
        context, "http://localhost:3000")).build();
    var file = new org.springframework.mock.web.MockMultipartFile("file", "image.png", "image/png", new byte[] {1, 2});
    mvc.perform(multipart("/member/image").file(file).header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.profileImageUrl").value("/member/image"));
    verify(members).saveProfileImage("owner@example.com", file);
    mvc.perform(multipart("/member/image").header("Authorization", "Bearer test"))
        .andExpect(status().isBadRequest());
    verify(members, times(1)).saveProfileImage(anyString(), org.mockito.ArgumentMatchers.any());
  }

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
    mvc.perform(get("/member")).andExpect(status().isUnauthorized());
    verifyNoInteractions(members);
    mvc.perform(get("/member").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("owner@example.com"))
        .andExpect(jsonPath("$.profileImageUrl").value("/member/image"));
    mvc.perform(get("/member/settings").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.voice").value("marin"));
    mvc.perform(patch("/member/settings").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"voice\":\"cedar\"}"))
        .andExpect(status().isNoContent());
    verify(members).saveSettings("owner@example.com", "cedar");
    mvc.perform(patch("/member/settings").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    verify(members, times(1)).saveSettings(anyString(), anyString());
    mvc.perform(get("/member/image").header("Authorization", "Bearer test").accept(MediaType.IMAGE_PNG))
        .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
        .andExpect(header().string("Cache-Control", "private, no-store")).andExpect(content().bytes(image));
    mvc.perform(delete("/member/sessions/current").header("Authorization", "Bearer test"))
        .andExpect(status().isNoContent());
    verify(jwt).revoke("owner@example.com", current);
  }
}
