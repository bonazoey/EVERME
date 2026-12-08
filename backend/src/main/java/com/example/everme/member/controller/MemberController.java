package com.example.everme.member.controller;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.jsonwebtoken.JwtException;
import jakarta.validation.Valid;
import org.springframework.dao.DuplicateKeyException;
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

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.common.FileUploadRequest;
import com.example.everme.member.dto.AccountRecoveryConfirmRequest;
import com.example.everme.member.dto.EmailVerificationConfirmRequest;
import com.example.everme.member.dto.EmailVerificationRequest;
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
import com.example.everme.member.service.JwtService;
import com.example.everme.member.service.EvermeSettingsService;
import com.example.everme.member.service.MemberService;
import com.example.everme.member.service.TwoFactorService;

// 회원가입·로그인·토큰 갱신과 내 정보·설정·로그인 세션 API를 제공한다.
@RestController
@RequestMapping(value = "/api/member", produces = "application/json")
public class MemberController {
    // 필드
    private final MemberService memberService;
    private final EvermeSettingsService evermeSettingsService;
    private final JwtService jwtService;
    private final EmailVerificationService emailVerificationService;
    private final TwoFactorService twoFactorService;
    // Authorization 헤더에서 인증된 회원 이메일을 꺼낸다.
    private final ApiMemberContext apiMemberContext;

    // 생성자
    public MemberController(MemberService memberService, EvermeSettingsService evermeSettingsService,
            JwtService jwtService, EmailVerificationService emailVerificationService,
            TwoFactorService twoFactorService, ApiMemberContext apiMemberContext) {
        this.memberService = memberService;
        this.evermeSettingsService = evermeSettingsService;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
        this.twoFactorService = twoFactorService;
        this.apiMemberContext = apiMemberContext;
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

    // 2단계 인증번호를 확인하고 액세스 토큰을 발급한다. 그사이 탈퇴한 회원이면 401이다.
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

    // 탈퇴한 계정의 복구 링크 메일을 요청한다. 탈퇴 계정이 아니면 400이다.
    @PostMapping(value = "/recovery/request")
    public ResponseEntity<Map<String, String>> requestAccountRecovery(
            @Valid @RequestBody PasswordResetRequest request) {
        if (!memberService.requestAccountRecovery(request.getEmail())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", "ACCOUNT_NOT_WITHDRAWN", "message", "탈퇴한 계정이 아닙니다."));
        }
        return ResponseEntity.accepted().build();
    }

    // 복구 링크의 토큰으로 탈퇴한 계정을 다시 활성화한다.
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

    // 아래는 내 정보·대화 설정·로그인 세션·보안 설정 API다.
    // 내 대화·기억 데이터를 JSON 파일로 내려받는다.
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

    // 내 프로필 이미지를 조회한다. 등록된 이미지가 없으면 404다.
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

    // 내 EVERME 설정(음성 등)을 조회한다.
    @GetMapping(value = "/settings")
    public ResponseEntity<Map<String, Object>> settings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(evermeSettingsService.getSettings(email));
    }

    // 내 EVERME 설정의 음성을 변경한다.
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

    // 활성 로그인 세션 목록을 조회하고 지금 요청한 세션을 current로 표시한다.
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

    // 현재 로그인 세션을 종료하고 리프레시 쿠키를 지운다.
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

    // 선택한 기기의 로그인 세션을 종료한다. 본인 세션이 아니거나 없으면 404다.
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

    // 모든 기기의 로그인 세션을 종료한다.
    @DeleteMapping(value = "/sessions")
    public ResponseEntity<Void> logoutAll(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        jwtService.revokeAllSessions(email);
        jwtService.clearRefreshCookie();
        return ResponseEntity.noContent().build();
    }

    // 2단계 인증 사용 여부를 조회한다.
    @GetMapping(value = "/two-factor")
    public ResponseEntity<Map<String, Boolean>> getTwoFactorSettings(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(Map.of("enabled", memberService.isTwoFactorEnabled(apiMemberContext.requireAuthenticatedEmail(authorization))));
    }

    // 2단계 인증 사용 여부를 변경한다.
    @PatchMapping(value = "/two-factor")
    public ResponseEntity<Void> updateTwoFactor(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody TwoFactorSettingsRequest request) {
        // enabled의 null은 TwoFactorSettingsRequest(@NotNull)에서 거절한다.
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Member member = new Member();
        member.setEmail(email);
        member.setTwoFactorEnabled(request.getEnabled());
        if (!memberService.updateTwoFactor(member)) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.noContent().build();
    }
}
