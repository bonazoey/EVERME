package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import com.example.everme.entity.Member;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

class JwtServiceTest {
    private static final String SECRET = "01234567890123456789012345678901";
    private final JwtService service = new JwtService(SECRET);

    JwtServiceTest() throws Exception {}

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
}
