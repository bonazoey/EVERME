package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import jakarta.servlet.http.Cookie;
import com.example.everme.entity.Member;
import com.example.everme.dao.AuthSessionDao;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JwtServiceTest {
    private static final String SECRET = "01234567890123456789012345678901";
    private final AuthSessionDao sessions = mock(AuthSessionDao.class);
    private final JwtService service = new JwtService(SECRET, sessions, false);

    JwtServiceTest() throws Exception {
        when(sessions.insertSession(any(), anyString(), anyString(), anyString(), any(), any())).thenReturn(1);
        when(sessions.isActive(any(), anyString())).thenReturn(true);
        when(sessions.selectMemberEmailForUpdate(anyString())).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletResponse browserRequest(UUID deviceId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("everme_device", deviceId.toString()));
        request.addHeader("User-Agent", "Chrome Android");
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        return response;
    }

    @Test
    void reloginRevokesOnlyTheSameAccountsBrowserSession() {
        Map<UUID, UUID> activeDevices = new HashMap<>();
        Map<UUID, String> activeMembers = new HashMap<>();
        doAnswer(call -> {
            String email = call.getArgument(0);
            UUID deviceId = call.getArgument(1);
            int removed = 0;
            for (UUID id : new java.util.ArrayList<>(activeDevices.keySet())) {
                if (deviceId.equals(activeDevices.get(id)) && email.equals(activeMembers.get(id))) {
                    activeDevices.remove(id);
                    activeMembers.remove(id);
                    removed++;
                }
            }
            return removed;
        }).when(sessions).updateRevokeDeviceSessions(anyString(), any());
        when(sessions.insertSession(any(), anyString(), anyString(), anyString(), any(), any()))
            .thenAnswer(call -> {
                activeDevices.put(call.getArgument(0), call.getArgument(5));
                activeMembers.put(call.getArgument(0), call.getArgument(1));
                return 1;
            });
        when(sessions.isActive(any(), anyString())).thenAnswer(call ->
            call.getArgument(1).equals(activeMembers.get(call.getArgument(0))));
        UUID phone = UUID.randomUUID();
        UUID computer = UUID.randomUUID();
        Member member = new Member(); member.setEmail("member@example.com");
        Member other = new Member(); other.setEmail("other@example.com");
        browserRequest(phone);
        String oldToken = "Bearer " + service.createToken(member);
        browserRequest(computer);
        String computerToken = "Bearer " + service.createToken(member);
        browserRequest(phone);
        String otherAccountToken = "Bearer " + service.createToken(other);
        browserRequest(phone);
        String newToken = "Bearer " + service.createToken(member);

        assertThrows(JwtException.class, () -> service.getEmail(oldToken));
        assertEquals("member@example.com", service.getEmail(newToken));
        assertEquals("member@example.com", service.getEmail(computerToken));
        assertEquals("other@example.com", service.getEmail(otherAccountToken));
        assertEquals(3, activeDevices.size());
    }

    @Test
    void issuesPersistentHttpOnlyCookieAndReusesItAcrossLogins() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSecure(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        Member member = new Member(); member.setEmail("member@example.com");
        service.createToken(member);
        String cookie = response.getHeader("Set-Cookie");
        assertNotNull(cookie);
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("Secure"));
        assertTrue(cookie.contains("SameSite=Lax"));
        assertTrue(cookie.contains("Path=/api/member"));
        UUID deviceId = UUID.fromString(cookie.split(";", 2)[0].split("=", 2)[1]);
        browserRequest(deviceId);
        service.createToken(member);
        verify(sessions, times(2)).updateRevokeDeviceSessions("member@example.com", deviceId);
    }

    @Test
    void replacesMalformedDeviceCookieAndLocksBeforeReplacingSession() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("everme_device", "bad-value"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
        Member member = new Member(); member.setEmail("member@example.com");
        service.createToken(member);
        ArgumentCaptor<UUID> device = ArgumentCaptor.forClass(UUID.class);
        var order = inOrder(sessions);
        order.verify(sessions).selectMemberEmailForUpdate("member@example.com");
        order.verify(sessions).updateRevokeDeviceSessions(eq("member@example.com"), device.capture());
        order.verify(sessions).insertSession(any(), eq("member@example.com"), anyString(), anyString(), any(), eq(device.getValue()));
        assertNotNull(device.getValue());
        assertFalse(response.getHeader("Set-Cookie").contains("bad-value"));
    }

    private String token(String subject, Date expiration, String secret) {
        var builder = Jwts.builder().subject(subject);
        if (expiration != null) builder.expiration(expiration);
        return builder.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }

    @Test
    void acceptsValidMemberToken() {
        Member member = new Member(); member.setEmail("member@example.com");
        assertEquals("member@example.com", service.getEmail("Bearer " + service.createToken(member)));
    }

    @Test
    void rejectsInvalidTokensAndClaims() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        assertThrows(JwtException.class, () -> service.getEmail(null));
        assertThrows(JwtException.class, () -> service.getEmail(" "));
        assertThrows(JwtException.class, () -> service.getEmail("invalid"));
        assertThrows(JwtException.class, () -> service.getEmail(token("invalid", future, SECRET)));
        assertThrows(JwtException.class, () -> service.getEmail(token("member@example.com", null, SECRET)));
        assertThrows(JwtException.class, () -> service.getEmail(token("member@example.com", new Date(0), SECRET)));
        assertThrows(JwtException.class, () -> service.getEmail(token("member@example.com", future, "12345678901234567890123456789012")));
    }

    @Test
    void revokedSessionInvalidatesSignedToken() throws Exception {
        AuthSessionDao sessions = mock(AuthSessionDao.class);
        when(sessions.insertSession(any(), eq("member@example.com"), anyString(), anyString(), any(), any())).thenReturn(1);
        when(sessions.isActive(any(), eq("member@example.com"))).thenReturn(true, false);
        when(sessions.selectMemberEmailForUpdate(anyString())).thenAnswer(call -> call.getArgument(0));
        JwtService tracked = new JwtService(SECRET, sessions, false);
        Member member = new Member(); member.setEmail("member@example.com");
        String authorization = "Bearer " + tracked.createToken(member);

        assertEquals("member@example.com", tracked.getEmail(authorization));
        assertThrows(JwtException.class, () -> tracked.getEmail(authorization));
        verify(sessions).insertSession(any(), eq("member@example.com"), anyString(), anyString(), any(), any());
    }
}
