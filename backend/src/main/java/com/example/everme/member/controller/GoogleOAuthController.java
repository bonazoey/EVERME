package com.example.everme.member.controller;

import java.net.URI;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.extern.slf4j.Slf4j;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.member.dto.GoogleConnectionDeleteRequest;
import com.example.everme.member.support.GoogleOAuthAttempt;
import com.example.everme.member.dto.GoogleOAuthCallbackRequest;
import com.example.everme.member.support.GoogleOAuthIdentity;
import com.example.everme.member.support.GoogleOAuthPending;
import com.example.everme.member.dto.GoogleSignupRequest;
import com.example.everme.member.entity.Member;
import com.example.everme.member.entity.SocialIdentities;
import com.example.everme.member.service.GoogleOAuthService;
import com.example.everme.member.service.JwtService;
import com.example.everme.member.service.MemberService;
import com.example.everme.member.service.TwoFactorService;

// Google 로그인·가입과 로그인한 회원의 Google 계정 연결·해제 API를 제공한다.
@RestController
@RequestMapping(value = "/api/member/oauth/google", produces = "application/json")
@Slf4j
public class GoogleOAuthController {
    // 상수
    // Google OAuth 진행 상태를 담는 HTTP 세션 속성 이름: 인증 시도, 로그인·가입 대기 정보, 콜백 처리 결과
    private static final String ATTEMPT = "googleAttempt";
    private static final String PENDING = "googlePending";
    private static final String RESULT = "googleResult";

    // 필드
    private final GoogleOAuthService googleOAuthService;
    private final MemberService memberService;
    private final JwtService jwtService;
    private final TwoFactorService twoFactorService;
    // Authorization 헤더에서 인증된 회원 이메일을 꺼낸다.
    private final ApiMemberContext apiMemberContext;
    // OAuth 콜백 후 이동할 프론트엔드 주소
    private final String frontendUrl;

    // 생성자
    public GoogleOAuthController(GoogleOAuthService googleOAuthService, MemberService memberService,
            JwtService jwtService, TwoFactorService twoFactorService, ApiMemberContext apiMemberContext,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        this.googleOAuthService = googleOAuthService;
        this.memberService = memberService;
        this.jwtService = jwtService;
        this.twoFactorService = twoFactorService;
        this.apiMemberContext = apiMemberContext;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    // Google 로그인·가입을 시작한다. 세션 ID를 바꾸고 인증 시도를 저장한 뒤 Google 인증 화면으로 보낸다.
    @GetMapping(value = "", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> startGoogleLogin(HttpServletRequest request) {
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        GoogleOAuthAttempt attempt = googleOAuthService.createAttempt(null);
        session.removeAttribute(PENDING);
        session.removeAttribute(RESULT);
        session.setAttribute(ATTEMPT, attempt);
        URI uri = googleOAuthService.buildAuthorizationUri(attempt);
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    // 로그인한 회원의 Google 계정 연결 여부를 조회한다.
    @GetMapping(value = "/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, Boolean>> getGoogleConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("connected", googleOAuthService.isConnected(email)));
    }

    // 로그인한 회원의 Google 계정 연결을 시작하고 인증 주소를 반환한다. 이미 연결돼 있으면 409다.
    @PostMapping(value = "/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> startGoogleConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        String email = apiMemberContext.email(authorization);
        if (googleOAuthService.isConnected(email)) {
            return ResponseEntity.status(409).build();
        }
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        GoogleOAuthAttempt attempt = googleOAuthService.createAttempt(email);
        URI uri = googleOAuthService.buildAuthorizationUri(attempt);
        session.setAttribute(ATTEMPT, attempt);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", uri.toString()));
    }

    // 비밀번호를 다시 확인한 뒤 Google 계정 연결을 해제한다. 비밀번호가 틀리면 403이다.
    @DeleteMapping(value = "/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> disconnectGoogleAccount(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody GoogleConnectionDeleteRequest body) {
        String email = apiMemberContext.email(authorization);
        Member login = new Member();
        login.setEmail(email);
        login.setPassword(body.getPassword());
        if (!"success".equals(memberService.validateLoginCredentials(login))) {
            return ResponseEntity.status(403).build();
        }
        googleOAuthService.unlinkGoogleAccount(email);
        return ResponseEntity.noContent().build();
    }

    // Google 인증 콜백을 처리한다. 인증 시도는 한 번만 쓰도록 세션에서 바로 지운다.
    // 계정 연결이면 설정 화면으로 결과를 보내고, 로그인·가입이면 결과를 세션에 남겨 /oauth/google/result에서 읽게 한다.
    @GetMapping(value = "/callback", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> handleGoogleCallback(@ModelAttribute GoogleOAuthCallbackRequest callback, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return redirect("/oauth/google/callback");
        }
        GoogleOAuthAttempt attempt;
        synchronized (session) {
            attempt = (GoogleOAuthAttempt) session.getAttribute(ATTEMPT);
            session.removeAttribute(ATTEMPT);
            session.removeAttribute(PENDING);
            session.removeAttribute(RESULT);
        }
        if (!googleOAuthService.isValidAttempt(attempt, callback.getState(), callback.getCode(), callback.getError())) {
            // 계정 연결 시도면 설정 화면으로, 로그인·가입 시도면 콜백 화면으로 돌려보낸다.
            if (attempt != null && attempt.getLinkEmail() != null) {
                return redirect("/settings?google=error");
            }
            return redirect("/oauth/google/callback");
        }
        try {
            GoogleOAuthIdentity identity = googleOAuthService.authenticate(callback.getCode(), attempt.getVerifier());
            if (attempt.getLinkEmail() != null) {
                Member member = memberService.getMember(attempt.getLinkEmail());
                if (member == null || !member.getIsActive()) {
                    return redirect("/settings?google=error");
                }
                SocialIdentities socialIdentity = new SocialIdentities();
                socialIdentity.setMemberEmail(attempt.getLinkEmail());
                socialIdentity.setProviderUserId(identity.getSubject());
                googleOAuthService.linkGoogleAccount(socialIdentity);
                return redirect("/settings?google=connected");
            }
            Member linked = googleOAuthService.getLinkedMember(identity);
            if (linked != null && !linked.getIsActive()) {
                session.setAttribute(RESULT, "withdrawn");
            } else if (linked != null) {
                session.setAttribute(PENDING, googleOAuthService.createPending(identity));
                session.setAttribute(RESULT, "login");
            } else if (googleOAuthService.emailExists(identity)) {
                session.setAttribute(RESULT, "existing");
            } else {
                session.setAttribute(PENDING, googleOAuthService.createPending(identity));
                session.setAttribute(RESULT, "signup");
            }
        } catch (RuntimeException ex) {
            if (attempt.getLinkEmail() != null) {
                if (ex instanceof DuplicateKeyException) {
                    return redirect("/settings?google=conflict");
                }
                return redirect("/settings?google=error");
            }
            log.warn("Google sign-in failed: {}", ex.getClass().getSimpleName());
        }
        return redirect("/oauth/google/callback");
    }

    // 콜백 결과를 한 번만 읽는다. 기존 회원이면 2단계 인증 또는 토큰 발급, 신규면 가입 화면, 그 외는 상태만 반환한다.
    @PostMapping(value = "/result", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> consumeGoogleLoginResult(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return ResponseEntity.status(401).build();
        }
        synchronized (session) {
            String result = (String) session.getAttribute(RESULT);
            session.removeAttribute(RESULT);
            if ("existing".equals(result) || "withdrawn".equals(result)) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", result));
            }
            GoogleOAuthPending pending = pendingGoogleSignIn(session);
            if (pending == null) {
                return ResponseEntity.status(401).build();
            }
            if ("signup".equals(result)) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "signup"));
            }
            if (!"login".equals(result)) {
                return ResponseEntity.status(401).build();
            }
            session.removeAttribute(PENDING);
            Member member = googleOAuthService.getLinkedMember(pending.getIdentity());
            if (member == null || !member.getIsActive()) {
                return ResponseEntity.status(401).build();
            }
            if (memberService.isTwoFactorEnabled(member.getEmail())) {
                String challenge = twoFactorService.createAndSendChallenge(member.getEmail());
                return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(Map.of("status", "twoFactor", "challenge", challenge));
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Map.of("status", "login", "token", jwtService.createSessionAndIssueTokens(member.getEmail())));
        }
    }

    // Google 가입 화면에 미리 채울 이메일·이름을 조회한다.
    @GetMapping(value = "/signup", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> signupInfo(HttpServletRequest request) {
        GoogleOAuthPending pending = pendingGoogleSignIn(request.getSession(false));
        if (pending == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("email", pending.getIdentity().getEmail(), "name", pending.getIdentity().getName()));
    }

    // 대기 중인 Google 인증 정보로 회원가입하고 토큰을 발급한다. 이미 가입된 계정이면 409다.
    @PostMapping(value = "/signup", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> signupWithGoogle(@Valid @RequestBody GoogleSignupRequest body,
            HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return ResponseEntity.status(401).build();
        }
        synchronized (session) {
            GoogleOAuthPending pending = pendingGoogleSignIn(session);
            if (pending == null) {
                return ResponseEntity.status(401).build();
            }
            try {
                Member member = new Member();
                member.setName(body.getName());
                member.setBirthDate(body.getBirthDate());
                member.setNationality(body.getNationality());
                member.setPhone(body.getPhone());
                member.setGender(body.getGender());
                SocialIdentities socialIdentity = new SocialIdentities();
                socialIdentity.setMemberEmail(pending.getIdentity().getEmail());
                socialIdentity.setProviderUserId(pending.getIdentity().getSubject());
                member = googleOAuthService.signup(socialIdentity, member);
                session.removeAttribute(PENDING);
                return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                        .body(Map.of("token", jwtService.createSessionAndIssueTokens(member.getEmail())));
            } catch (DuplicateKeyException exception) {
                session.removeAttribute(PENDING);
                return ResponseEntity.status(409).body(Map.of("code", "ACCOUNT_EXISTS"));
            }
        }
    }

    // 설정된 프론트엔드 주소로 이동하며 인증 응답의 캐시를 막는다.
    private ResponseEntity<Void> redirect(String destination) {
        URI uri = URI.create(frontendUrl + destination);
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    // 유효한 Google 인증 대기 정보만 반환하고 만료된 세션 값은 제거한다.
    private GoogleOAuthPending pendingGoogleSignIn(HttpSession session) {
        if (session == null) {
            return null;
        }
        GoogleOAuthPending value = googleOAuthService.getActivePendingSignup((GoogleOAuthPending) session.getAttribute(PENDING));
        if (value == null) {
            session.removeAttribute(PENDING);
            return null;
        }
        return value;
    }
}
