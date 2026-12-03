package com.example.everme.service;

import java.util.Date;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.List;
import com.example.everme.entity.AuthSessions;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.everme.dao.AuthSessionDao;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Service
public class JwtService {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+$");
    private static final String DEVICE_COOKIE = "everme_device";
    private static final String DEVICE_ATTRIBUTE = JwtService.class.getName() + ".deviceId";
    private final SecretKey secretKey;
    private final AuthSessionDao authSessionDao;
    private final boolean secureCookie;

    public JwtService(@Value("${jwt.secret.key}") String jwtSecretKey, AuthSessionDao authSessionDao,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie) throws Exception {
        byte[] bytes = (jwtSecretKey).getBytes("UTF-8");

        secretKey = Keys.hmacShaKeyFor(bytes);
        this.authSessionDao = authSessionDao;
        this.secureCookie = secureCookie;
    }

    // 같은 회원·브라우저의 기존 세션 종료와 새 세션 등록을 함께 커밋한다.
    @Transactional
    public String createToken(String email) {
        // 유효시간 24시간
        Instant expiresAt = Instant.now().plusSeconds(24 * 60 * 60);
        Date date = Date.from(expiresAt);
        UUID sessionId = UUID.randomUUID();
        UUID deviceId = null;
        String agent = "", ip = "";
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            var request = attributes.getRequest();
            agent = request.getHeader("User-Agent") == null ? "" : request.getHeader("User-Agent");
            ip = request.getRemoteAddr() == null ? "" : request.getRemoteAddr();
            deviceId = browserDeviceId(request, attributes.getResponse());
        }
        if (authSessionDao.selectMemberEmailForUpdate(email) == null) {
            throw new JwtException("로그인할 수 없는 회원입니다.");
        }
        if (deviceId != null) authSessionDao.updateRevokeDeviceSessions(email, deviceId);
        AuthSessions session = new AuthSessions();
        session.setId(sessionId);
        session.setMemberEmail(email);
        session.setDeviceId(deviceId);
        session.setUserAgent(agent.substring(0, Math.min(agent.length(), 500)));
        session.setIpAddress(ip.substring(0, Math.min(ip.length(), 45)));
        session.setExpiresAt(OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
        if (authSessionDao.insertSession(session) != 1) {
            throw new IllegalStateException("Failed to create login session");
        }
        String jwt = Jwts.builder()
                // JWT의 subject에는 사용자의 식별값을 저장
                .subject(email)
                .id(sessionId.toString())
                .expiration(date)
                .signWith(secretKey)
                .compact();
        return jwt;
    }

    // 쿠키는 인증 수단이 아닌 브라우저 구분값이며 로그아웃 후에도 유지한다.
    private UUID browserDeviceId(HttpServletRequest request, HttpServletResponse response) {
        if (request.getAttribute(DEVICE_ATTRIBUTE) instanceof UUID existing) return existing;
        UUID deviceId = null;
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (!DEVICE_COOKIE.equals(cookie.getName())) continue;
                try {
                    UUID parsed = UUID.fromString(cookie.getValue());
                    if (parsed.toString().equals(cookie.getValue())) deviceId = parsed;
                } catch (IllegalArgumentException ignored) {
                    // 잘못된 식별자는 새 값으로 교체한다.
                }
                break;
            }
        }
        if (deviceId == null) deviceId = UUID.randomUUID();
        request.setAttribute(DEVICE_ATTRIBUTE, deviceId);
        if (response != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(DEVICE_COOKIE, deviceId.toString())
                    .httpOnly(true).secure(secureCookie || request.isSecure()).sameSite("Lax")
                    .path("/").maxAge(Duration.ofDays(365)).build().toString());
        }
        return deviceId;
    }

    // Authorization 헤더에서 토큰을 꺼내 서명·만료와 이메일을 검증한다.
    public String getEmail(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new JwtException("유효하지 않은 인증 정보입니다.");
        }
        String token = authorization.substring(7);
        if (token.isBlank())
            throw new JwtException("유효하지 않은 토큰입니다.");
        Claims claims = Jwts.parser()
                .verifyWith(secretKey) // 발급할 때 사용한 키로 서명 검증
                .build()
                .parseSignedClaims(token) // 서명과 만료 시간 확인
                .getPayload();

        String email = claims.getSubject();

        if (email == null || email.isBlank() || email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()
                || claims.getExpiration() == null) {
            throw new JwtException("유효하지 않은 토큰입니다.");
        }

        UUID id;
        try { id = UUID.fromString(claims.getId()); }
        catch (RuntimeException exception) { throw new JwtException("유효하지 않은 로그인 세션입니다."); }
        if (!authSessionDao.isActive(id, email)) throw new JwtException("종료된 로그인 세션입니다.");

        return email;
    }

    public UUID sessionId(String authorization) {
        getEmail(authorization);
        String token = authorization.substring(7);
        String id = Jwts.parser().verifyWith(secretKey).build().parseSignedClaims(token).getPayload().getId();
        return UUID.fromString(id);
    }

    public List<AuthSessions> sessions(String email) {
        return authSessionDao.selectAllActive(email);
    }

    public boolean revoke(String email, UUID id) {
        return authSessionDao.revoke(id, email) == 1;
    }

    public void revokeAll(String email) {
        authSessionDao.revokeAll(email);
    }
}
