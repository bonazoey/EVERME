package com.example.everme.service;

import com.example.everme.dao.AuthSessionDao;
import com.example.everme.entity.AuthSessions;
import io.jsonwebtoken.JwtException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JwtServiceTests {
  private AuthSessionDao dao;
  private JwtService service;
  private MockHttpServletResponse response;

  @BeforeEach
  void setup() throws Exception {
    dao = mock(AuthSessionDao.class);
    service = new JwtService("0123456789012345678901234567890123456789012345678901234567890123", dao, false);
    response = new MockHttpServletResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest(), response));
    when(dao.selectMemberEmailForUpdate("test@example.com")).thenReturn("test@example.com");
    when(dao.insertSession(any(AuthSessions.class))).thenReturn(1);
    when(dao.isActive(any(UUID.class), eq("test@example.com"))).thenReturn(true);
    when(dao.revoke(any(UUID.class), eq("test@example.com"))).thenReturn(1);
  }

  @AfterEach
  void cleanup() {
    RequestContextHolder.resetRequestAttributes();
  }

  private String refreshCookie() {
    for (String cookie : response.getHeaders("Set-Cookie")) {
      if (cookie.startsWith("everme_refresh=")) {
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Lax"));
        return cookie.substring("everme_refresh=".length(), cookie.indexOf(';'));
      }
    }
    throw new AssertionError("리프레시 쿠키가 없습니다.");
  }

  @Test
  void accessAndRefreshTokensCannotBeInterchanged() {
    String access = service.createToken("test@example.com");
    String refresh = refreshCookie();
    assertEquals("test@example.com", service.getEmail("Bearer " + access));
    assertThrows(JwtException.class, () -> service.getEmail("Bearer " + refresh));
    assertThrows(JwtException.class, () -> service.refresh(access));
  }

  @Test
  void refreshReplacesSessionAndIssuesNewAccessToken() {
    String access = service.createToken("test@example.com");
    UUID oldId = service.sessionId("Bearer " + access);
    String next = service.refresh(refreshCookie());
    verify(dao).revoke(oldId, "test@example.com");
    assertNotEquals(oldId, service.sessionId("Bearer " + next));
  }

  @Test
  void revokedSessionCannotRefresh() {
    service.createToken("test@example.com");
    String refresh = refreshCookie();
    when(dao.isActive(any(UUID.class), anyString())).thenReturn(false);
    assertThrows(JwtException.class, () -> service.refresh(refresh));
    verify(dao, times(1)).insertSession(any(AuthSessions.class));
  }

  @Test
  void missingRefreshTokenIsRejected() {
    assertThrows(JwtException.class, () -> service.refresh(null));
  }
}
