package com.example.everme.controller;

import com.example.everme.dto.member.*;
import java.util.ArrayList;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.GoogleOAuthService;
import com.example.everme.service.GoogleOAuthService.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import com.example.everme.entity.Member;
import com.example.everme.service.JwtService;
import com.example.everme.service.MemberService;
import com.example.everme.service.EmailVerificationService;
import com.example.everme.service.TwoFactorService;
import jakarta.validation.Valid;

import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;

@RestController
@RequestMapping(value = "/api/member", produces = "application/json")
@Slf4j
public class MemberController {

    private final MemberService memberService;
    private final JwtService jwtService;
    private final EmailVerificationService emailVerificationService;
    private final TwoFactorService twoFactorService;

    private final GoogleOAuthService googleOAuthService;
    private final ApiMemberContext apiMemberContext;
    private final String frontendUrl;
    private final SecureRandom random = new SecureRandom();
    private static final String ATTEMPT = "googleAttempt";
    private static final String PENDING = "googlePending";
    private static final String RESULT = "googleResult";

    public MemberController(MemberService memberService, JwtService jwtService,
            EmailVerificationService emailVerificationService, TwoFactorService twoFactorService,
            GoogleOAuthService googleOAuthService, ApiMemberContext apiMemberContext,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        this.memberService = memberService;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
        this.twoFactorService = twoFactorService;
        this.googleOAuthService = googleOAuthService;
        this.apiMemberContext = apiMemberContext;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    /** 회원가입용 이메일 인증번호 발송 요청. */
    @PostMapping(value = "/email-verifications")
    public ResponseEntity<Void> requestEmailVerification(@Valid @RequestBody EmailVerificationRequest request) {
        emailVerificationService.sendCode(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** 인증번호 확인 후 회원가입용 인증 증표 발급. */
    @PostMapping(value = "/email-verifications/confirm")
    public ResponseEntity<Map<String, String>> confirmEmailVerification(
            @Valid @RequestBody EmailVerificationConfirmRequest request) {
        return ResponseEntity.ok(
                Map.of("verificationToken", emailVerificationService.confirm(request.getEmail(), request.getCode())));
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
            emailVerificationService.signupVerified(request.getEmail(), request.getVerificationToken(),
                    () -> memberService.signup(member));
        } catch (DuplicateKeyException exception) {
            return ResponseEntity.status(409)
                    .body(Map.of("message", "이미 가입된 이메일입니다. 로그인해 주세요."));
        }

        Member dbMember = memberService.getMember(member.getEmail());

        String token = jwtService.createToken(dbMember);
        Map<String, String> map = new HashMap<>();
        map.put("token", token);
        return ResponseEntity.status(201).body(map);
    }

    /** FR-002: 로그인. */
    @PostMapping(value = "/login")
    public ResponseEntity<Map<String, String>> login(@Valid @RequestBody LoginRequest request) {
        Member member = new Member();
        member.setEmail(request.getEmail());
        member.setPassword(request.getPassword());
        String result = memberService.login(member);

        if ("withdrawn".equals(result)) {
            return ResponseEntity.status(403)
                    .body(Map.of("code", "ACCOUNT_WITHDRAWN", "message", "탈퇴된 계정입니다."));
        }
        if (!"success".equals(result)) {
            return ResponseEntity.status(401)
                    .body(Map.of("message", "이메일 또는 비밀번호가 올바르지 않습니다."));
        }
        if (memberService.twoFactorEnabled(member.getEmail())) {
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .body(Map.of("status", "twoFactor", "challenge", twoFactorService.start(member.getEmail())));
        }
        String token = jwtService.createToken(member);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("token", token));
    }

    @PostMapping(value = "/login/confirm")
    public ResponseEntity<Map<String, String>> confirmLogin(@RequestBody Map<String, String> request) {
        String email = twoFactorService.confirm(request.get("challenge"), request.get("code"));
        Member member = memberService.getMember(email);
        if (member == null || !member.getIsActive()) return ResponseEntity.status(401).build();
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("token", jwtService.createToken(member)));
    }

    // /** FR-003: 로그아웃. */ 프론트단에서 로그아웃처리
    // @PostMapping(value = "/logout")
    // public ResponseEntity<?> logout() {
    // return null;
    // }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping(value = "/account-recovery-requests")
    public ResponseEntity<Map<String, String>> requestAccountRecovery(
            @Valid @RequestBody PasswordResetRequest request) {
        if (!memberService.requestAccountRecovery(request.getEmail())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", "ACCOUNT_NOT_WITHDRAWN", "message", "탈퇴한 계정이 아닙니다."));
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping(value = "/account-recoveries")
    public ResponseEntity<Void> recoverAccount(@Valid @RequestBody AccountRecoveryConfirmRequest request) {
        memberService.recoverAccount(request.getToken());
        return ResponseEntity.noContent().build();
    }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping(value = "/password-reset-requests")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        memberService.requestPasswordReset(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** FR-005: 본인 인증 토큰으로 비밀번호 재설정. */
    @PostMapping(value = "/password-resets")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody PasswordChangeRequest request) {
        memberService.resetPassword(request.getToken(), request.getNewPassword());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleInvalidRequest(MethodArgumentNotValidException exception) throws MethodArgumentNotValidException {
        // 기존 계정 API의 입력 검증 오류는 Spring MVC의 기본 처리 계약을 유지한다.
        Class<?> requestType = exception.getParameter().getParameterType();
        if (requestType == ProfileRequest.class || requestType == SettingsRequest.class) throw exception;
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", "INVALID_REQUEST", "message", "입력한 정보를 확인해 주세요."));
    }

    // Google OAuth의 state·PKCE 검증과 세션 내 결과 교환을 관리한다.
    private String randomValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ResponseEntity<Void> redirect(String destination) {
        URI uri = URI.create(frontendUrl + destination);
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    @GetMapping(value = "/oauth/google", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> start(HttpServletRequest request) {
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        String state = randomValue();
        String verifier = randomValue();
        session.removeAttribute(PENDING);
        session.removeAttribute(RESULT);
        session.setAttribute(ATTEMPT, new GoogleOAuthAttempt(state, verifier, Instant.now().plusSeconds(600), null));
        URI uri = googleOAuthService.authorizationUri(state, challenge(verifier));
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    @GetMapping(value = "/oauth/google/connection", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, Boolean>> connection(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("connected", googleOAuthService.isConnected(email)));
    }

    @PostMapping(value = "/oauth/google/connection/start", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> startConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        String email = apiMemberContext.email(authorization);
        if (googleOAuthService.isConnected(email))
            return ResponseEntity.status(409).build();
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        String state = randomValue(), verifier = randomValue();
        URI uri = googleOAuthService.authorizationUri(state, challenge(verifier));
        session.setAttribute(ATTEMPT, new GoogleOAuthAttempt(state, verifier, Instant.now().plusSeconds(600), email));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", uri.toString()));
    }

    @PostMapping(value = "/oauth/google/connection/delete", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> disconnect(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody Map<String, String> body) {
        String email = apiMemberContext.email(authorization);
        Member login = new Member();
        login.setEmail(email);
        login.setPassword(body.get("password"));
        if (!"success".equals(memberService.login(login)))
            return ResponseEntity.status(403).build();
        googleOAuthService.unlink(email);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/oauth/google/callback", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return redirect("/oauth/google/callback");
        GoogleOAuthAttempt attempt;
        synchronized (session) {
            attempt = (GoogleOAuthAttempt) session.getAttribute(ATTEMPT);
            session.removeAttribute(ATTEMPT);
            session.removeAttribute(PENDING);
            session.removeAttribute(RESULT);
        }
        if (attempt == null || !attempt.getExpiresAt().isAfter(Instant.now()) || state == null || code == null
                || error != null
                || !MessageDigest.isEqual(attempt.getState().getBytes(StandardCharsets.UTF_8),
                        state.getBytes(StandardCharsets.UTF_8))) {
            return redirect(attempt != null && attempt.getLinkEmail() != null ? "/settings?google=error"
                    : "/oauth/google/callback");
        }
        try {
            Identity identity = googleOAuthService.authenticate(code, attempt.getVerifier());
            if (attempt.getLinkEmail() != null) {
                Member member = memberService.getMember(attempt.getLinkEmail());
                if (member == null || !member.getIsActive())
                    return redirect("/settings?google=error");
                googleOAuthService.link(attempt.getLinkEmail(), identity);
                return redirect("/settings?google=connected");
            }
            Member linked = googleOAuthService.linkedMember(identity);
            if (linked != null && !linked.getIsActive())
                session.setAttribute(RESULT, "withdrawn");
            else if (linked != null) {
                session.setAttribute(PENDING, new GoogleOAuthPending(identity, Instant.now().plusSeconds(600)));
                session.setAttribute(RESULT, "login");
            } else if (googleOAuthService.emailExists(identity))
                session.setAttribute(RESULT, "existing");
            else {
                session.setAttribute(PENDING, new GoogleOAuthPending(identity, Instant.now().plusSeconds(600)));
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

    private GoogleOAuthPending pending(HttpSession session) {
        if (session == null)
            return null;
        GoogleOAuthPending value = (GoogleOAuthPending) session.getAttribute(PENDING);
        if (value == null || !value.getExpiresAt().isAfter(Instant.now())) {
            session.removeAttribute(PENDING);
            return null;
        }
        return value;
    }

    @PostMapping(value = "/oauth/google/result", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> result(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return ResponseEntity.status(401).build();
        synchronized (session) {
            String result = (String) session.getAttribute(RESULT);
            session.removeAttribute(RESULT);
            if ("existing".equals(result) || "withdrawn".equals(result))
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", result));
            GoogleOAuthPending pending = pending(session);
            if (pending == null)
                return ResponseEntity.status(401).build();
            if ("signup".equals(result))
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "signup"));
            if (!"login".equals(result))
                return ResponseEntity.status(401).build();
            session.removeAttribute(PENDING);
            Member member = googleOAuthService.linkedMember(pending.getIdentity());
            if (member == null || !member.getIsActive())
                return ResponseEntity.status(401).build();
            if (memberService.twoFactorEnabled(member.getEmail())) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "twoFactor", "challenge", twoFactorService.start(member.getEmail())));
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Map.of("status", "login", "token", jwtService.createToken(member)));
        }
    }

    @GetMapping(value = "/oauth/google/signup", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> signupInfo(HttpServletRequest request) {
        GoogleOAuthPending pending = pending(request.getSession(false));
        if (pending == null)
            return ResponseEntity.status(401).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("email", pending.getIdentity().email(), "name", pending.getIdentity().name()));
    }

    @PostMapping(value = "/oauth/google/signup", produces = MediaType.ALL_VALUE)
    public ResponseEntity<Map<String, String>> signup(@Valid @RequestBody GoogleSignupRequest body,
            HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return ResponseEntity.status(401).build();
        synchronized (session) {
            GoogleOAuthPending pending = pending(session);
            if (pending == null)
                return ResponseEntity.status(401).build();
            try {
                Member member = googleOAuthService.signup(pending.getIdentity(), body);
                session.removeAttribute(PENDING);
                return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                        .body(Map.of("token", jwtService.createToken(member)));
            } catch (DuplicateKeyException exception) {
                session.removeAttribute(PENDING);
                return ResponseEntity.status(409).body(Map.of("code", "ACCOUNT_EXISTS"));
            }
        }
    }

    // 내 정보·대화 설정·로그인 세션·보안 설정
    @GetMapping(value = "/data-export")
    public ResponseEntity<Map<String, Object>> exportData(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=everme-data.json")
                .body(memberService.exportData(email));
    }

    /** FR-006: 내 프로필. */
    @GetMapping(value = "")
    public ResponseEntity<Map<String, Object>> profile(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        Member member = memberService.getMember(email);

        Map<String, Object> profile = new HashMap<>();
        profile.put("name", member.getName());
        profile.put("email", member.getEmail());
        profile.put("birthDate", member.getBirthDate());
        profile.put("nationality", member.getNationality());
        profile.put("phone", member.getPhone());
        profile.put("gender", member.getGender());
        profile.put("profileImageUrl", memberService.hasProfileImage(email) ? "/api/member/profile-image" : "");
        return ResponseEntity.ok(profile);
    }

    /** FR-006: 프로필 변경. */
    @PatchMapping(value = "")
    public ResponseEntity<Map<String, Object>> updateProfile(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody ProfileRequest request) {
        String email = apiMemberContext.email(authorization);
        if (!memberService.updateProfile(email, request)) return ResponseEntity.status(401).build();
        return profile(authorization);
    }

    /** FR-006: 프로필 이미지 업로드. */
    @PostMapping(value = "/profile-image", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> uploadProfileImage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam("file") MultipartFile file) {
        String email = apiMemberContext.email(authorization);
        memberService.saveProfileImage(email, file);
        return ResponseEntity.ok(Map.of("profileImageUrl", "/api/member/profile-image"));
    }

    @GetMapping(value = "/profile-image", produces = {"image/png", "image/jpeg"})
    public ResponseEntity<byte[]> profileImage(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        Map<String, Object> image = memberService.profileImage(email);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) image.get("contentType")))
                .header("Cache-Control", "private, no-store").body((byte[]) image.get("image"));
    }

    /** FR-007: 로그인한 회원을 비활성화한다. */
    @DeleteMapping(value = "")
    public ResponseEntity<Void> withdraw(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        if (!memberService.withdraw(email)) return ResponseEntity.status(401).build();
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/conversation-settings")
    public ResponseEntity<Map<String, Object>> settings(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok(memberService.getSettings(email));
    }

    @PatchMapping(value = "/conversation-settings")
    public ResponseEntity<Void> updateSettings(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody SettingsRequest request) {
        String email = apiMemberContext.email(authorization);
        if (request.getVoice() == null && (request.getPersonalityPrompt() == null || request.getPersonalityPrompt().isBlank())) return ResponseEntity.badRequest().build();
        if (request.getPersonalityPrompt() != null && request.getPersonalityPrompt().isBlank()) return ResponseEntity.badRequest().build();
        memberService.saveSettings(email, request.getVoice(), request.getPersonalityPrompt());
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/login-sessions")
    public ResponseEntity<List<Map<String, Object>>> loginSessions(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        UUID current = jwtService.sessionId(authorization);
        List<Map<String, Object>> sessions = new ArrayList<>();
        for (Map<String, Object> row : jwtService.sessions(email)) {
            Map<String, Object> item = new HashMap<>(row);
            item.put("current", current.toString().equals(row.get("id").toString()));
            sessions.add(item);
        }
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(sessions);
    }

    @DeleteMapping(value = "/login-sessions/current")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        jwtService.revoke(email, jwtService.sessionId(authorization));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(value = "/login-sessions/{id}")
    public ResponseEntity<Void> logoutDevice(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID id) {
        String email = apiMemberContext.email(authorization);
        if (!jwtService.revoke(email, id)) return ResponseEntity.notFound().build();
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping(value = "/login-sessions")
    public ResponseEntity<Void> logoutAll(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        jwtService.revokeAll(email);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/two-factor")
    public ResponseEntity<Map<String, Boolean>> twoFactor(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(Map.of("enabled", memberService.twoFactorEnabled(apiMemberContext.email(authorization))));
    }

    @PatchMapping(value = "/two-factor")
    public ResponseEntity<Void> updateTwoFactor(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody Map<String, Boolean> request) {
        String email = apiMemberContext.email(authorization);
        Boolean enabled = request.get("enabled");
        if (enabled == null) return ResponseEntity.badRequest().build();
        if (!memberService.updateTwoFactor(email, enabled)) return ResponseEntity.status(401).build();
        return ResponseEntity.noContent().build();
    }
}
