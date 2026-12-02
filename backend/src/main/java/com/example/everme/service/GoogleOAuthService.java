package com.example.everme.service;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SocialAccountDao;
import com.example.everme.dto.member.GoogleSignupRequest;
import com.example.everme.entity.Member;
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

    public URI authorizationUri(String state, String challenge) {
        if (clientId.isBlank() || clientSecret.isBlank()) throw new IllegalStateException("Google OAuth is not configured");
        return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId).queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code").queryParam("scope", "openid email profile")
                .queryParam("state", state).queryParam("code_challenge", challenge)
                .queryParam("code_challenge_method", "S256").build().encode().toUri();
    }

    public Identity authenticate(String code, String verifier) {
        var form = new LinkedMultiValueMap<String, String>();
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

    public Member linkedMember(Identity identity) {
        String email = socialAccountDao.findMemberEmail("google", identity.subject());
        return email == null ? null : memberDao.selectForLogin(email);
    }

    public boolean emailExists(Identity identity) {
        return memberDao.selectForLogin(identity.email()) != null;
    }

    public boolean isConnected(String email) { return socialAccountDao.findSubject("google", email) != null; }
    public void link(String email, Identity identity) {
        if (isConnected(email) || socialAccountDao.findMemberEmail("google", identity.subject()) != null) throw new DuplicateKeyException("Already linked");
        socialAccountDao.insert("google", identity.subject(), email);
    }
    public void unlink(String email) { socialAccountDao.delete("google", email); }

    @Transactional
    public Member signup(Identity identity, GoogleSignupRequest request) {
        if (socialAccountDao.findMemberEmail("google", identity.subject()) != null || emailExists(identity)) {
            throw new DuplicateKeyException("Account already exists");
        }
        Member member = new Member();
        member.setEmail(identity.email()); member.setName(request.getName().trim()); member.setBirthDate(request.getBirthDate());
        member.setNationality(request.getNationality().trim()); member.setPhone(request.getPhone().trim()); member.setGender(request.getGender());
        // A random secret prevents password login until the member explicitly sets a password.
        member.setPassword(UUID.randomUUID().toString() + "A1");
        memberService.signup(member);
        socialAccountDao.insert("google", identity.subject(), identity.email());
        return member;
    }
}
