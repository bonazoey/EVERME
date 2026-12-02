package com.example.everme.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.JwtService;
import com.example.everme.service.MemberService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LoginSessionManagementTests {
  @Test
  void listsOnlyOwnersSessionsAndRevokesSelectedOrAll() {
    ApiMemberContext context = mock(ApiMemberContext.class);
    JwtService jwt = mock(JwtService.class);
    UUID current = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    when(context.email("Bearer token")).thenReturn("owner@example.com");
    when(jwt.sessionId("Bearer token")).thenReturn(current);
    when(jwt.sessions("owner@example.com")).thenReturn(List.of(
        Map.of("id", current, "userAgent", "current"), Map.of("id", other, "userAgent", "other")));
    when(jwt.revoke("owner@example.com", other)).thenReturn(true);
    MemberController controller = new MemberController(mock(MemberService.class), jwt, mock(com.example.everme.service.EmailVerificationService.class), mock(com.example.everme.service.TwoFactorService.class), mock(com.example.everme.service.GoogleOAuthService.class), context, "http://localhost:3000");

    var listed = controller.loginSessions("Bearer token").getBody();
    assertNotNull(listed);
    assertEquals(true, listed.getFirst().get("current"));
    assertEquals(false, listed.getLast().get("current"));
    assertEquals(204, controller.logoutDevice("Bearer token", other).getStatusCode().value());
    assertEquals(404, controller.logoutDevice("Bearer token", UUID.randomUUID()).getStatusCode().value());
    assertEquals(204, controller.logoutAll("Bearer token").getStatusCode().value());
    verify(jwt).revokeAll("owner@example.com");
  }
}
