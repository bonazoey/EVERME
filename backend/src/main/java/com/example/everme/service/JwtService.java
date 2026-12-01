package com.example.everme.service;

import java.util.Date;
import java.util.regex.Pattern;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.example.everme.entity.Member;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@Service
public class JwtService {
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+$");
    private final SecretKey secretKey;

    public JwtService(@Value("${jwt.secret.key}") String jwtSecretKey) throws Exception {
        byte[] bytes = (jwtSecretKey).getBytes("UTF-8");

        secretKey = Keys.hmacShaKeyFor(bytes);
    }

    public String createToken(Member member) {
        // 유효시간 24시간
        Date date = new Date(new Date().getTime() + 1000 * 1 * 60 * 60 * 24);
        String jwt = Jwts.builder()
                // JWT의 subject에는 사용자의 식별값을 저장
                .subject(member.getEmail())
                .expiration(date)
                .signWith(secretKey)
                .compact();
        return jwt;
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

        return email;
    }
}
