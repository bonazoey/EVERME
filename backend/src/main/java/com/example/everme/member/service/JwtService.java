package com.example.everme.member.service;

import java.util.Date;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import com.example.everme.member.entity.AuthSessions;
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

import com.example.everme.member.dao.AuthSessionsDao;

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
    private static final long ACCESS_SECONDS = 15 * 60;
    private static final long REFRESH_SECONDS = 14 * 24 * 60 * 60;
    private static final String DEVICE_ATTRIBUTE = JwtService.class.getName() + ".deviceId";
    private final SecretKey secretKey;
    private final AuthSessionsDao authSessionsDao;
    private final boolean secureCookie;

    public JwtService(@Value("${jwt.secret.key}") String jwtSecretKey, AuthSessionsDao authSessionsDao,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie) throws Exception {
        byte[] bytes = (jwtSecretKey).getBytes("UTF-8");

        secretKey = Keys.hmacShaKeyFor(bytes);
        this.authSessionsDao = authSessionsDao;
        this.secureCookie = secureCookie;
    }

    // 같은 회원·브라우저의 기존 세션 종료와 새 세션 등록을 함께 커밋한다.
    @Transactional
    public String createSessionAndIssueTokens(String email) {
        // 세션은 리프레시 토큰의 만료까지 유지한다.
        Instant expiresAt = Instant.now().plusSeconds(REFRESH_SECONDS);
        UUID sessionId = UUID.randomUUID();
        UUID deviceId = null;
        String agent = "", ip = "";
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            agent = Objects.requireNonNullElse(request.getHeader("User-Agent"), "");
            ip = Objects.requireNonNullElse(request.getRemoteAddr(), "");
            deviceId = browserDeviceId(request, attributes.getResponse());
        }
        if (authSessionsDao.selectMemberEmailForUpdate(email) == null) {
            throw new JwtException("로그인할 수 없는 회원입니다.");
        }
        if (deviceId != null) authSessionsDao.updateRevokeDeviceSessions(email, deviceId);
        AuthSessions session = new AuthSessions();
        session.setId(sessionId);
        session.setMemberEmail(email);
        session.setDeviceId(deviceId);
        session.setUserAgent(agent.substring(0, Math.min(agent.length(), 500)));
        session.setIpAddress(ip.substring(0, Math.min(ip.length(), 45)));
        session.setExpiresAt(OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
        if (authSessionsDao.insertSession(session) != 1) {
            throw new IllegalStateException("Failed to create login session");
        }
        writeRefreshCookie(buildSignedToken(email, sessionId, "refresh", expiresAt), REFRESH_SECONDS);
        return buildSignedToken(email, sessionId, "access", Instant.now().plusSeconds(ACCESS_SECONDS));
    }

    private String buildSignedToken(String email, UUID sessionId, String type, Instant expiresAt) {
        return Jwts.builder()
                // JWT의 subject에는 사용자의 식별값을 저장
                .subject(email)
                .id(sessionId.toString())
                .claim("tokenType", type)
                .issuedAt(new Date())
                .expiration(Date.from(expiresAt))
                .signWith(secretKey)
                .compact();
    }

    // 회원 잠금 후 기존 세션을 교체하여 사용한 리프레시 토큰의 재사용을 차단한다.
    @Transactional
    public String refreshLoginSession(String refreshToken) {
        Claims claims = parseToken(refreshToken, "refresh");
        String email = claims.getSubject();
        UUID id = UUID.fromString(claims.getId());
        AuthSessions current = new AuthSessions();
        current.setId(id);
        current.setMemberEmail(email);
        if (authSessionsDao.selectMemberEmailForUpdate(email) == null
                || !authSessionsDao.selectSessionActive(id, email) || authSessionsDao.deleteSession(current) != 1) {
            throw new JwtException("종료된 로그인 세션입니다.");
        }
        return createSessionAndIssueTokens(email);
    }

    public void clearRefreshCookie() {
        writeRefreshCookie("", 0);
    }

    private void writeRefreshCookie(String value, long maxAge) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && attributes.getResponse() != null) {
            attributes.getResponse().addHeader(HttpHeaders.SET_COOKIE,
                    ResponseCookie.from("everme_refresh", value).httpOnly(true)
                            .secure(secureCookie || attributes.getRequest().isSecure()).sameSite("Lax")
                            .path("/").maxAge(maxAge).build().toString());
        }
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
    public String requireAccessTokenEmail(String authorization) {
        return accessClaims(authorization).getSubject();
    }

    // 액세스 토큰을 한 번만 파싱해 서명·만료·이메일·활성 세션을 검증한다. 빈 토큰은 parseToken에서 거절한다.
    private Claims accessClaims(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new JwtException("유효하지 않은 인증 정보입니다.");
        }
        Claims claims = parseToken(authorization.substring(7), "access");
        if (!authSessionsDao.selectSessionActive(UUID.fromString(claims.getId()), claims.getSubject())) {
            throw new JwtException("종료된 로그인 세션입니다.");
        }
        return claims;
    }

    private Claims parseToken(String token, String type) {
        if (token == null || token.isBlank()) throw new JwtException("토큰이 필요합니다.");
        Claims claims = Jwts.parser()
                .verifyWith(secretKey) // 발급할 때 사용한 키로 서명 검증
                .build()
                .parseSignedClaims(token) // 서명과 만료 시간 확인
                .getPayload();

        String email = claims.getSubject();

        if (email == null || email.isBlank() || email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()
                || claims.getExpiration() == null || !type.equals(claims.get("tokenType", String.class))) {
            throw new JwtException("유효하지 않은 토큰입니다.");
        }

        try {
            UUID.fromString(claims.getId());
        } catch (RuntimeException exception) {
            throw new JwtException("유효하지 않은 로그인 세션입니다.");
        }
        return claims;
    }

    public UUID requireSessionId(String authorization) {
        return UUID.fromString(accessClaims(authorization).getId());
    }

    public List<AuthSessions> getActiveSessions(String email) {
        return authSessionsDao.selectAllActiveSessions(email);
    }

    // 로그인·토큰 갱신과 같은 회원 잠금을 건다. 트랜잭션 안에서 불러야 하며 활성 회원이 아니면 false다.
    public boolean lockActiveMember(String email) {
        return authSessionsDao.selectMemberEmailForUpdate(email) != null;
    }

    public void revokeAllSessions(String email) {
        authSessionsDao.deleteAllSessions(email);
    }
    // 컨트롤러가 만든 AuthSessions 엔티티(세션 ID·본인 이메일)로 지정 로그인 세션을 종료한다. 이미 종료됐거나 남의 세션이면 false다.
    public boolean revokeSession(AuthSessions session) {
        return authSessionsDao.deleteSession(session) == 1;
    }
}
