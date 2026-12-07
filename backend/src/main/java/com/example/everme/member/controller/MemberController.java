package com.example.everme.member.controller;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.extern.slf4j.Slf4j;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.common.FileUploadRequest;
import com.example.everme.member.dto.AccountRecoveryConfirmRequest;
import com.example.everme.member.dto.EmailVerificationConfirmRequest;
import com.example.everme.member.dto.EmailVerificationRequest;
import com.example.everme.member.dto.GoogleConnectionDeleteRequest;
import com.example.everme.member.dto.GoogleOAuthAttempt;
import com.example.everme.member.dto.GoogleOAuthCallbackRequest;
import com.example.everme.member.dto.GoogleOAuthPending;
import com.example.everme.member.dto.GoogleSignupRequest;
import com.example.everme.member.dto.LoginConfirmRequest;
import com.example.everme.member.dto.LoginRequest;
import com.example.everme.member.dto.PasswordChangeRequest;
import com.example.everme.member.dto.PasswordResetRequest;
import com.example.everme.member.dto.ProfileRequest;
import com.example.everme.member.dto.SettingsRequest;
import com.example.everme.member.dto.SignupRequest;
import com.example.everme.member.dto.TwoFactorSettingsRequest;
import com.example.everme.member.entity.AuthSessions;
import com.example.everme.member.entity.EvermeSettings;
import com.example.everme.member.entity.Member;
import com.example.everme.member.service.EmailVerificationService;
import com.example.everme.member.service.GoogleOAuthService.Identity;
import com.example.everme.member.service.GoogleOAuthService;
import com.example.everme.member.service.JwtService;
import com.example.everme.member.service.EvermeSettingsService;
import com.example.everme.member.service.MemberService;
import com.example.everme.member.service.TwoFactorService;

@RestController
@RequestMapping(value = "/api/member", produces = "application/json")
@Slf4j
public class MemberController {
    private static final String ATTEMPT = "googleAttempt";
    private static final String PENDING = "googlePending";
    private static final String RESULT = "googleResult";

    private final MemberService memberService;
    private final EvermeSettingsService evermeSettingsService;
    private final JwtService jwtService;
    private final EmailVerificationService emailVerificationService;
    private final TwoFactorService twoFactorService;

    private final GoogleOAuthService googleOAuthService;
    private final ApiMemberContext apiMemberContext;
    private final String frontendUrl;

    public MemberController(MemberService memberService, EvermeSettingsService evermeSettingsService,
            JwtService jwtService,
            EmailVerificationService emailVerificationService, TwoFactorService twoFactorService,
            GoogleOAuthService googleOAuthService, ApiMemberContext apiMemberContext,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        this.memberService = memberService;
        this.evermeSettingsService = evermeSettingsService;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
        this.twoFactorService = twoFactorService;
        this.googleOAuthService = googleOAuthService;
        this.apiMemberContext = apiMemberContext;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    /** 회원가입용 이메일 인증번호 발송 요청. */
    @PostMapping(value = "/email")
    public ResponseEntity<Void> requestEmailVerification(@Valid @RequestBody EmailVerificationRequest request) {
        emailVerificationService.sendCode(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** 인증번호 확인 후 회원가입용 인증 증표 발급. */
    @PostMapping(value = "/email/confirm")
    public ResponseEntity<Map<String, String>> confirmEmailVerification(
            @Valid @RequestBody EmailVerificationConfirmRequest request) {
        String verificationToken = emailVerificationService.confirmVerificationCode(request.getEmail(), request.getCode());
        return ResponseEntity.ok(Map.of("verificationToken", verificationToken));
    }

    /** FR-001,008: 회원가입. */
    @PostMapping(value = "/signup")
    public ResponseEntity<Map<String, String>> signup(@Valid @RequestBody SignupRequest request) {
        Member member = new Member();
        member.setEmail(request.getEmail());
        member.setPassword(request.getPassword());
        member.setBirthDate(request.getBirthDate());
        member.setName(request.getName());
        member.setGender(request.getGender());
        member.setNationality(request.getNationality());
        member.setPhone(request.getPhone());

        try {
            emailVerificationService.signupWithVerifiedEmail(member, request.getVerificationToken());
        } catch (DuplicateKeyException exception) {
            return ResponseEntity.status(409)
                    .body(Map.of("message", "이미 가입된 이메일입니다. 로그인해 주세요."));
        }

        Member dbMember = memberService.getMember(member.getEmail());

        String token = jwtService.createSessionAndIssueTokens(dbMember.getEmail());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("token", token));
    }

    /** FR-002: 로그인. */
    @PostMapping(value = "/login")
    public ResponseEntity<Map<String, String>> login(@Valid @RequestBody LoginRequest request) {
        Member member = new Member();
        member.setEmail(request.getEmail());
        member.setPassword(request.getPassword());
        String loginResult = memberService.validateLoginCredentials(member);

        if ("withdrawn".equals(loginResult)) {
            return ResponseEntity.status(403)
                    .body(Map.of("code", "ACCOUNT_WITHDRAWN", "message", "탈퇴된 계정입니다."));
        }
        if (!"success".equals(loginResult)) {
            return ResponseEntity.status(401)
                    .body(Map.of("message", "이메일 또는 비밀번호가 올바르지 않습니다."));
        }
        if (memberService.isTwoFactorEnabled(member.getEmail())) {
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .body(Map.of("status", "twoFactor", "challenge", twoFactorService.createAndSendChallenge(member.getEmail())));
        }
        String token = jwtService.createSessionAndIssueTokens(member.getEmail());
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("token", token));
    }

    @PostMapping(value = "/login/confirm")
    public ResponseEntity<Map<String, String>> confirmLogin(@Valid @RequestBody LoginConfirmRequest request) {
        String email = twoFactorService.verifyChallengeCode(request.getChallenge(), request.getCode());
        Member member = memberService.getMember(email);
        if (member == null || !member.getIsActive()) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("token", jwtService.createSessionAndIssueTokens(member.getEmail())));
    }

    // HttpOnly 쿠키의 리프레시 토큰으로 액세스 토큰과 세션을 교체한다.
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(
            @CookieValue(value = "everme_refresh", required = false) String refreshToken,
            @RequestHeader(value = "X-Refresh-Token", required = false) String refreshHeader) {
        if (!"true".equals(refreshHeader)) {
            return ResponseEntity.status(403).build();
        }
        try {
            String accessToken = jwtService.refreshLoginSession(refreshToken);
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .body(Map.of("token", accessToken, "accessToken", accessToken));
        } catch (JwtException exception) {
            jwtService.clearRefreshCookie();
            return ResponseEntity.status(401).header("Cache-Control", "no-store")
                    .body(Map.of("message", "다시 로그인해 주세요."));
        }
    }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping(value = "/recovery/request")
    public ResponseEntity<Map<String, String>> requestAccountRecovery(
            @Valid @RequestBody PasswordResetRequest request) {
        if (!memberService.requestAccountRecovery(request.getEmail())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", "ACCOUNT_NOT_WITHDRAWN", "message", "탈퇴한 계정이 아닙니다."));
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping(value = "/recovery")
    public ResponseEntity<Void> recoverAccount(@Valid @RequestBody AccountRecoveryConfirmRequest request) {
        memberService.recoverAccount(request.getToken());
        return ResponseEntity.noContent().build();
    }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping(value = "/password/request")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        memberService.requestPasswordReset(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** FR-005: 본인 인증 토큰으로 비밀번호 재설정. */
    @PostMapping(value = "/password")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody PasswordChangeRequest request) {
        Member member = new Member();
        member.setPassword(request.getNewPassword());
        memberService.resetPassword(request.getToken(), member);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/oauth/google", produces = MediaType.ALL_VALUE)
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

    @GetMapping(value = "/oauth/google/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, Boolean>> getGoogleConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("connected", googleOAuthService.isConnected(email)));
    }

    @PostMapping(value = "/oauth/google/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> startGoogleConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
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

    @DeleteMapping(value = "/oauth/google/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> disconnectGoogleAccount(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody GoogleConnectionDeleteRequest body) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Member login = new Member();
        login.setEmail(email);
        login.setPassword(body.getPassword());
        if (!"success".equals(memberService.validateLoginCredentials(login))) {
            return ResponseEntity.status(403).build();
        }
        googleOAuthService.unlinkGoogleAccount(email);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/oauth/google/callback", produces = MediaType.ALL_VALUE)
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
            return redirect(attempt != null && attempt.getLinkEmail() != null ? "/settings?google=error"
                    : "/oauth/google/callback");
        }
        try {
            Identity identity = googleOAuthService.authenticate(callback.getCode(), attempt.getVerifier());
            if (attempt.getLinkEmail() != null) {
                Member member = memberService.getMember(attempt.getLinkEmail());
                if (member == null || !member.getIsActive()) {
                    return redirect("/settings?google=error");
                }
                googleOAuthService.linkGoogleAccount(attempt.getLinkEmail(), identity);
                return redirect("/settings?google=connected");
            }
            Member linked = googleOAuthService.getLinkedMember(identity);
            if (linked != null && !linked.getIsActive())
                session.setAttribute(RESULT, "withdrawn");
            else if (linked != null) {
                session.setAttribute(PENDING, googleOAuthService.createPending(identity));
                session.setAttribute(RESULT, "login");
            } else if (googleOAuthService.emailExists(identity))
                session.setAttribute(RESULT, "existing");
            else {
                session.setAttribute(PENDING, googleOAuthService.createPending(identity));
                session.setAttribute(RESULT, "signup");
            }
        } catch (RuntimeException ex) {
            if (attempt.getLinkEmail() != null)
                return redirect(
                        ex instanceof DuplicateKeyException ? "/settings?google=conflict" : "/settings?google=error");
            log.warn("Google sign-in failed: {}",
                    ex.getClass().getSimpleName());
        }
        return redirect("/oauth/google/callback");
    }

    @PostMapping(value = "/oauth/google/result", produces = MediaType.ALL_VALUE)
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

    @GetMapping(value = "/oauth/google/signup", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> signupInfo(HttpServletRequest request) {
        GoogleOAuthPending pending = pendingGoogleSignIn(request.getSession(false));
        if (pending == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("email", pending.getIdentity().email(), "name", pending.getIdentity().name()));
    }

    @PostMapping(value = "/oauth/google/signup", produces = MediaType.ALL_VALUE)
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
                member = googleOAuthService.signup(pending.getIdentity(), member);
                session.removeAttribute(PENDING);
                return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                        .body(Map.of("token", jwtService.createSessionAndIssueTokens(member.getEmail())));
            } catch (DuplicateKeyException exception) {
                session.removeAttribute(PENDING);
                return ResponseEntity.status(409).body(Map.of("code", "ACCOUNT_EXISTS"));
            }
        }
    }

    // 내 정보·대화 설정·로그인 세션·보안 설정
    @GetMapping(value = "/export")
    public ResponseEntity<Map<String, Object>> exportData(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=everme-data.json")
                .body(memberService.exportData(email));
    }

    /** FR-006: 내 프로필. */
    @GetMapping(value = "")
    public ResponseEntity<Map<String, Object>> profile(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Member member = memberService.getMember(email);

        Map<String, Object> profile = new HashMap<>();
        profile.put("name", member.getName());
        profile.put("email", member.getEmail());
        profile.put("birthDate", member.getBirthDate());
        profile.put("nationality", member.getNationality());
        profile.put("phone", member.getPhone());
        profile.put("gender", member.getGender());
        profile.put("profileImageUrl", memberService.hasProfileImage(email) ? "/api/member/image" : "");
        return ResponseEntity.ok(profile);
    }

    /** FR-006: 프로필 변경. */
    @PatchMapping(value = "")
    public ResponseEntity<Map<String, Object>> updateProfile(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody ProfileRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Member member = new Member();
        member.setEmail(email);
        member.setName(request.getName());
        member.setBirthDate(request.getBirthDate());
        member.setNationality(request.getNationality());
        member.setPhone(request.getPhone());
        member.setGender(request.getGender());
        if (!memberService.updateProfile(member)) {
            return ResponseEntity.status(401).build();
        }
        return profile(authorization);
    }

    /** FR-006: 프로필 이미지 업로드. */
    @PostMapping(value = "/image", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> uploadProfileImage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute FileUploadRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        memberService.saveProfileImage(email, request.getFile());
        return ResponseEntity.ok(Map.of("profileImageUrl", "/api/member/image"));
    }

    @GetMapping(value = "/image", produces = {"image/png", "image/jpeg"})
    public ResponseEntity<byte[]> getProfileImage(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Map<String, Object> image = memberService.getProfileImage(email);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) image.get("contentType")))
                .header("Cache-Control", "private, no-store").body((byte[]) image.get("image"));
    }

    /** FR-007: 로그인한 회원을 비활성화한다. */
    @DeleteMapping(value = "")
    public ResponseEntity<Void> withdraw(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        if (!memberService.withdraw(email)) {
            return ResponseEntity.status(401).build();
        }
        jwtService.clearRefreshCookie();
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/settings")
    public ResponseEntity<Map<String, Object>> settings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(evermeSettingsService.getSettings(email));
    }

    @PatchMapping(value = "/settings")
    public ResponseEntity<Void> updateSettings(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody SettingsRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        EvermeSettings settings = new EvermeSettings();
        settings.setMemberEmail(email);
        settings.setVoiceCode(request.getVoice());
        evermeSettingsService.saveSettings(settings);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/sessions")
    public ResponseEntity<List<Map<String, Object>>> getLoginSessions(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        UUID currentSessionId = jwtService.requireSessionId(authorization);
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (AuthSessions row : jwtService.getActiveSessions(email)) {
            Map<String, Object> item = new HashMap<>();
            item.put("id", row.getId());
            item.put("userAgent", row.getUserAgent());
            item.put("ipAddress", row.getIpAddress());
            item.put("createdAt", row.getCreatedAt());
            item.put("expiresAt", row.getExpiresAt());
            item.put("current", currentSessionId.equals(row.getId()));
            sessions.add(item);
        }
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(sessions);
    }

    @DeleteMapping(value = "/sessions/current")
    public ResponseEntity<Void> logout(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        AuthSessions session = new AuthSessions();
        session.setMemberEmail(email);
        session.setId(jwtService.requireSessionId(authorization));
        jwtService.revokeSession(session);
        jwtService.clearRefreshCookie();
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(value = "/sessions/{id}")
    public ResponseEntity<Void> logoutDevice(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID id) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        AuthSessions session = new AuthSessions();
        session.setMemberEmail(email);
        session.setId(id);
        if (!jwtService.revokeSession(session)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(value = "/sessions")
    public ResponseEntity<Void> logoutAll(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        jwtService.revokeAllSessions(email);
        jwtService.clearRefreshCookie();
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/two-factor")
    public ResponseEntity<Map<String, Boolean>> getTwoFactorSettings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(Map.of("enabled", memberService.isTwoFactorEnabled(apiMemberContext.requireAuthenticatedEmail(authorization))));
    }

    @PatchMapping(value = "/two-factor")
    public ResponseEntity<Void> updateTwoFactor(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody TwoFactorSettingsRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Boolean enabled = request.getEnabled();
        if (enabled == null) {
            return ResponseEntity.badRequest().build();
        }
        Member member = new Member();
        member.setEmail(email);
        member.setTwoFactorEnabled(enabled);
        if (!memberService.updateTwoFactor(member)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.noContent().build();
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
