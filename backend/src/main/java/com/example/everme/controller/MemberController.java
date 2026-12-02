package com.example.everme.controller;

import com.example.everme.dto.*;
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

    public MemberController(MemberService memberService, JwtService jwtService,
            EmailVerificationService emailVerificationService, TwoFactorService twoFactorService) {
        this.memberService = memberService;
        this.jwtService = jwtService;
        this.emailVerificationService = emailVerificationService;
        this.twoFactorService = twoFactorService;
    }

    /** 회원가입용 이메일 인증번호 발송 요청. */
    @PostMapping("/email-verifications")
    public ResponseEntity<Void> requestEmailVerification(@Valid @RequestBody EmailVerificationRequest request) {
        emailVerificationService.sendCode(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** 인증번호 확인 후 회원가입용 인증 증표 발급. */
    @PostMapping("/email-verifications/confirm")
    public ResponseEntity<Map<String, String>> confirmEmailVerification(
            @Valid @RequestBody EmailVerificationConfirmRequest request) {
        return ResponseEntity.ok(
                Map.of("verificationToken", emailVerificationService.confirm(request.getEmail(), request.getCode())));
    }

    /** FR-001,008: 회원가입. */
    @PostMapping("/signup")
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
    @PostMapping("/login")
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

    @PostMapping("/login/confirm")
    public ResponseEntity<Map<String, String>> confirmLogin(@RequestBody Map<String, String> request) {
        String email = twoFactorService.confirm(request.get("challenge"), request.get("code"));
        Member member = memberService.getMember(email);
        if (member == null || !member.getIsActive()) return ResponseEntity.status(401).build();
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("token", jwtService.createToken(member)));
    }

    // /** FR-003: 로그아웃. */ 프론트단에서 로그아웃처리
    // @PostMapping("/logout")
    // public ResponseEntity<?> logout() {
    // return null;
    // }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping("/account-recovery-requests")
    public ResponseEntity<Map<String, String>> requestAccountRecovery(
            @Valid @RequestBody PasswordResetRequest request) {
        if (!memberService.requestAccountRecovery(request.getEmail())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("code", "ACCOUNT_NOT_WITHDRAWN", "message", "탈퇴한 계정이 아닙니다."));
        }
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/account-recoveries")
    public ResponseEntity<Void> recoverAccount(@Valid @RequestBody AccountRecoveryConfirmRequest request) {
        memberService.recoverAccount(request.getToken());
        return ResponseEntity.noContent().build();
    }

    /** FR-005: 재설정 이메일 요청. */
    @PostMapping("/password-reset-requests")
    public ResponseEntity<Void> requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        memberService.requestPasswordReset(request.getEmail());
        return ResponseEntity.accepted().build();
    }

    /** FR-005: 본인 인증 토큰으로 비밀번호 재설정. */
    @PostMapping("/password-resets")
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody PasswordChangeRequest request) {
        memberService.resetPassword(request.getToken(), request.getNewPassword());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleInvalidRequest(MethodArgumentNotValidException exception) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", "INVALID_REQUEST", "message", "입력한 정보를 확인해 주세요."));
    }
}
