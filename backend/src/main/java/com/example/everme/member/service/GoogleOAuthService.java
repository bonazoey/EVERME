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
import com.example.everme.member.dao.SocialIdentitiesDao;
import com.example.everme.member.support.EmailNormalizer;
import com.example.everme.member.support.GoogleOAuthAttempt;
import com.example.everme.member.support.GoogleOAuthIdentity;
import com.example.everme.member.support.GoogleOAuthPending;
import com.example.everme.member.entity.Member;
import com.example.everme.member.entity.SocialIdentities;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

// Google OAuth 로그인·가입·계정 연결의 인증 주소 생성, 토큰 교환, 회원 연결을 담당한다.
@Service
public class GoogleOAuthService {
    // 상수
    // state·PKCE verifier 생성에 사용하는 난수 생성기
    private static final SecureRandom RANDOM = new SecureRandom();
    // social_identities.provider에 저장하는 Google 제공자 값
    private static final String PROVIDER = "google";

    // 필드
    // Google 토큰·사용자 정보 API 호출 클라이언트
    private final WebClient webClient;
    private final MemberDao memberDao;
    private final SocialIdentitiesDao socialIdentitiesDao;
    private final MemberService memberService;
    // Google OAuth 클라이언트 설정
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;

    // 생성자
    public GoogleOAuthService(WebClient.Builder builder, MemberDao memberDao, SocialIdentitiesDao socialIdentitiesDao, MemberService memberService,
            @Value("${google.client-id:}") String clientId,
            @Value("${google.client-secret:}") String clientSecret,
            @Value("${google.redirect-uri}") String redirectUri) {
        this.webClient = builder.build();
        this.memberDao = memberDao;
        this.socialIdentitiesDao = socialIdentitiesDao;
        this.memberService = memberService;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri;
    }

    // Google 인증 화면 주소를 만든다. 클라이언트 설정이 없으면 시작하지 않는다.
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

    // 시도 정보의 state와 verifier에서 계산한 PKCE challenge로 인증 주소를 만든다.
    public URI buildAuthorizationUri(GoogleOAuthAttempt attempt) {
        return buildAuthorizationUri(attempt.getState(), challenge(attempt.getVerifier()));
    }

    // 콜백이 만료 전 시도와 같은 state로 오류 없이 code를 받았는지 확인한다.
    public boolean isValidAttempt(GoogleOAuthAttempt attempt, String state, String code, String error) {
        return attempt != null && attempt.getExpiresAt().isAfter(Instant.now()) && state != null && code != null
                && error == null && MessageDigest.isEqual(attempt.getState().getBytes(StandardCharsets.UTF_8),
                        state.getBytes(StandardCharsets.UTF_8));
    }

    // 만료되지 않은 로그인·가입 대기 정보만 반환한다.
    public GoogleOAuthPending getActivePendingSignup(GoogleOAuthPending pending) {
        return pending != null && pending.getExpiresAt().isAfter(Instant.now()) ? pending : null;
    }

    // 인증된 Google 계정으로 10분간 유효한 대기 정보를 만든다.
    public GoogleOAuthPending createPending(GoogleOAuthIdentity identity) {
        return new GoogleOAuthPending(identity, Instant.now().plusSeconds(600));
    }

    // URL에 그대로 쓸 수 있는 32바이트 난수 문자열을 만든다.
    private String randomValue() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // PKCE S256 방식으로 verifier의 challenge를 계산한다.
    private String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    // code를 액세스 토큰으로 교환하고 이메일 확인이 끝난 Google 사용자 정보만 반환한다.
    public GoogleOAuthIdentity authenticate(String code, String verifier) {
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
        // 일반 가입과 같은 회원 ID가 되도록 Google 이메일도 소문자로 맞춘다.
        return new GoogleOAuthIdentity(sub, EmailNormalizer.normalize(email), user.get("name") instanceof String name ? name : "");
    }

    // Google 계정에 연결된 회원을 조회한다. 탈퇴 회원도 포함하며 연결이 없으면 null이다.
    public Member getLinkedMember(GoogleOAuthIdentity identity) {
        String email = socialIdentitiesDao.selectMemberEmail(googleIdentity(null, identity.getSubject()));
        return email == null ? null : memberDao.selectForLogin(email);
    }

    // Google 계정과 같은 이메일로 가입한 회원이 있는지 확인한다.
    public boolean emailExists(GoogleOAuthIdentity identity) {
        return memberDao.selectForLogin(identity.getEmail()) != null;
    }

    // 회원 계정에 Google 계정이 연결돼 있는지 확인한다.
    public boolean isConnected(String email) { return socialIdentitiesDao.selectProviderUserId(googleIdentity(email, null)) != null; }

    // 회원과 Google 계정이 모두 아직 연결되지 않았을 때만 연결한다. 제공자는 요청 값이 아니라 서버가 Google로 정한다.
    public void linkGoogleAccount(SocialIdentities socialIdentity) {
        socialIdentity.setProvider(PROVIDER);
        if (isConnected(socialIdentity.getMemberEmail()) || socialIdentitiesDao.selectMemberEmail(socialIdentity) != null) throw new DuplicateKeyException("Already linked");
        socialIdentitiesDao.insertSocialAccount(socialIdentity);
    }

    // 회원의 Google 계정 연결을 해제한다.
    public void unlinkGoogleAccount(String email) { socialIdentitiesDao.deleteSocialAccount(googleIdentity(email, null)); }

    // Google 계정으로 회원을 가입시키고 계정 연결을 같은 트랜잭션에서 저장한다.
    // socialIdentity의 회원 이메일은 인증된 Google 이메일, 제공자 사용자 식별자는 Google sub다.
    @Transactional
    public Member signup(SocialIdentities socialIdentity, Member member) {
        socialIdentity.setProvider(PROVIDER);
        if (socialIdentitiesDao.selectMemberEmail(socialIdentity) != null
                || memberDao.selectForLogin(socialIdentity.getMemberEmail()) != null) {
            throw new DuplicateKeyException("Account already exists");
        }
        member.setEmail(socialIdentity.getMemberEmail());
        member.setName(member.getName().trim());
        member.setNationality(member.getNationality().trim());
        member.setPhone(member.getPhone().trim());
        // 임의 비밀번호를 넣어 회원이 직접 비밀번호를 설정하기 전에는 비밀번호 로그인을 막는다.
        member.setPassword(UUID.randomUUID().toString() + "A1");
        memberService.signup(member);
        socialIdentitiesDao.insertSocialAccount(socialIdentity);
        return member;
    }

    // DAO 조회·삭제에 넘길 Google 연결 엔티티를 만든다. 조건에 쓰지 않는 값은 null이다.
    private static SocialIdentities googleIdentity(String memberEmail, String providerUserId) {
        SocialIdentities socialIdentity = new SocialIdentities();
        socialIdentity.setProvider(PROVIDER);
        socialIdentity.setMemberEmail(memberEmail);
        socialIdentity.setProviderUserId(providerUserId);
        return socialIdentity;
    }
}
