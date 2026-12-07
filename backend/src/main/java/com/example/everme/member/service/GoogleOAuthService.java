package com.example.everme.member.service;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import com.example.everme.member.dao.MemberDao;
import com.example.everme.member.dao.SocialAccountDao;
import com.example.everme.member.dto.GoogleOAuthAttempt;
import com.example.everme.member.dto.GoogleOAuthPending;
import com.example.everme.member.entity.Member;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

@Service
public class GoogleOAuthService {
    private static final SecureRandom RANDOM = new SecureRandom();
    public record Identity(String subject, String email, String name) {}
    private final WebClient webClient;
    private final MemberDao memberDao;
    private final SocialAccountDao socialAccountDao;
    private final MemberService memberService;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;

    public GoogleOAuthService(WebClient.Builder builder, MemberDao memberDao, SocialAccountDao socialAccountDao, MemberService memberService,
            @Value("${google.client-id:}") String clientId,
            @Value("${google.client-secret:}") String clientSecret,
            @Value("${google.redirect-uri}") String redirectUri) {
        this.webClient = builder.build(); this.memberDao = memberDao; this.socialAccountDao = socialAccountDao;
        this.memberService = memberService; this.clientId = clientId; this.clientSecret = clientSecret; this.redirectUri = redirectUri;
    }

    public URI buildAuthorizationUri(String state, String challenge) {
        if (clientId.isBlank() || clientSecret.isBlank()) throw new IllegalStateException("Google OAuth is not configured");
        return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId).queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code").queryParam("scope", "openid email profile")
                .queryParam("state", state).queryParam("code_challenge", challenge)
                .queryParam("code_challenge_method", "S256").build().encode().toUri();
    }

    // 로그인·계정 연결에 같은 state·PKCE 길이와 만료 정책을 적용한다.
    public GoogleOAuthAttempt createAttempt(String linkEmail) {
        return new GoogleOAuthAttempt(randomValue(), randomValue(), Instant.now().plusSeconds(600), linkEmail);
    }

    public URI buildAuthorizationUri(GoogleOAuthAttempt attempt) {
        return buildAuthorizationUri(attempt.getState(), challenge(attempt.getVerifier()));
    }

    public boolean isValidAttempt(GoogleOAuthAttempt attempt, String state, String code, String error) {
        return attempt != null && attempt.getExpiresAt().isAfter(Instant.now()) && state != null && code != null
                && error == null && MessageDigest.isEqual(attempt.getState().getBytes(StandardCharsets.UTF_8),
                        state.getBytes(StandardCharsets.UTF_8));
    }

    public GoogleOAuthPending getActivePendingSignup(GoogleOAuthPending pending) {
        return pending != null && pending.getExpiresAt().isAfter(Instant.now()) ? pending : null;
    }

    public GoogleOAuthPending createPending(Identity identity) {
        return new GoogleOAuthPending(identity, Instant.now().plusSeconds(600));
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public Identity authenticate(String code, String verifier) {
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<String, String>();
        form.add("code", code); form.add("client_id", clientId); form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri); form.add("grant_type", "authorization_code"); form.add("code_verifier", verifier);
        Map<?, ?> token = webClient.post().uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).bodyValue(form).retrieve().bodyToMono(Map.class).block(Duration.ofSeconds(10));
        if (token == null || !(token.get("access_token") instanceof String accessToken) || accessToken.isBlank()) throw new IllegalStateException("Google token missing");
        Map<?, ?> user = webClient.get().uri("https://openidconnect.googleapis.com/v1/userinfo")
                .headers(headers -> headers.setBearerAuth(accessToken)).retrieve().bodyToMono(Map.class).block(Duration.ofSeconds(10));
        if (user == null || !(user.get("sub") instanceof String sub) || sub.isBlank()
                || !(user.get("email") instanceof String email) || email.isBlank() || !Boolean.TRUE.equals(user.get("email_verified"))) {
            throw new IllegalStateException("Google account email is not verified");
        }
        return new Identity(sub, email, user.get("name") instanceof String name ? name : "");
    }

    public Member getLinkedMember(Identity identity) {
        String email = socialAccountDao.selectMemberEmail("google", identity.subject());
        return email == null ? null : memberDao.selectForLogin(email);
    }

    public boolean emailExists(Identity identity) {
        return memberDao.selectForLogin(identity.email()) != null;
    }

    public boolean isConnected(String email) { return socialAccountDao.selectProviderSubject("google", email) != null; }
    public void linkGoogleAccount(String email, Identity identity) {
        if (isConnected(email) || socialAccountDao.selectMemberEmail("google", identity.subject()) != null) throw new DuplicateKeyException("Already linked");
        socialAccountDao.insertSocialAccount("google", identity.subject(), email);
    }
    public void unlinkGoogleAccount(String email) { socialAccountDao.deleteSocialAccount("google", email); }

    @Transactional
    public Member signup(Identity identity, Member member) {
        if (socialAccountDao.selectMemberEmail("google", identity.subject()) != null || emailExists(identity)) {
            throw new DuplicateKeyException("Account already exists");
        }
        member.setEmail(identity.email());
        member.setName(member.getName().trim());
        member.setNationality(member.getNationality().trim());
        member.setPhone(member.getPhone().trim());
        // A random secret prevents password login until the member explicitly sets a password.
        member.setPassword(UUID.randomUUID().toString() + "A1");
        memberService.signup(member);
        socialAccountDao.insertSocialAccount("google", identity.subject(), identity.email());
        return member;
    }
}
