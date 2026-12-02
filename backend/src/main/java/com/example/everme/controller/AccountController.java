package com.example.everme.controller;

import java.util.ArrayList;

import jakarta.validation.Valid;

import com.example.everme.dto.*;
import com.example.everme.common.ApiMemberContext;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.example.everme.entity.Member;
import com.example.everme.service.MemberService;
import com.example.everme.service.JwtService;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.HashMap;
import org.springframework.http.HttpHeaders;

@RestController
@RequestMapping(value = "/api/me", produces = "application/json")
public class AccountController {

    private final ApiMemberContext apiMemberContext;
    private final MemberService memberService;
    private final JwtService jwtService;

    public AccountController(ApiMemberContext apiMemberContext, MemberService memberService, JwtService jwtService) {
        this.apiMemberContext = apiMemberContext;
        this.memberService = memberService;
        this.jwtService = jwtService;
    }

    @GetMapping("/data-export")
    public ResponseEntity<Map<String, Object>> exportData(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=everme-data.json")
                .body(memberService.exportData(email));
    }

    /** FR-006: 내 프로필. */
    @GetMapping("")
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
        profile.put("profileImageUrl", memberService.hasProfileImage(email) ? "/api/me/profile-image" : "");
        return ResponseEntity.ok(profile);
    }

    /** FR-006: 프로필 변경. */
    @PatchMapping("")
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
        return ResponseEntity.ok(Map.of("profileImageUrl", "/api/me/profile-image"));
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
    @DeleteMapping("")
    public ResponseEntity<Void> withdraw(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        if (!memberService.withdraw(email)) return ResponseEntity.status(401).build();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/conversation-settings")
    public ResponseEntity<Map<String, Object>> settings(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok(memberService.getSettings(email));
    }

    @PatchMapping("/conversation-settings")
    public ResponseEntity<Void> updateSettings(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody SettingsRequest request) {
        String email = apiMemberContext.email(authorization);
        if (request.getVoice() == null && (request.getPersonalityPrompt() == null || request.getPersonalityPrompt().isBlank())) return ResponseEntity.badRequest().build();
        if (request.getPersonalityPrompt() != null && request.getPersonalityPrompt().isBlank()) return ResponseEntity.badRequest().build();
        memberService.saveSettings(email, request.getVoice(), request.getPersonalityPrompt());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/login-sessions")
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

    @DeleteMapping("/login-sessions/current")
    public ResponseEntity<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        jwtService.revoke(email, jwtService.sessionId(authorization));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/login-sessions/{id}")
    public ResponseEntity<Void> logoutDevice(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID id) {
        String email = apiMemberContext.email(authorization);
        if (!jwtService.revoke(email, id)) return ResponseEntity.notFound().build();
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/login-sessions")
    public ResponseEntity<Void> logoutAll(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        jwtService.revokeAll(email);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/two-factor")
    public ResponseEntity<Map<String, Boolean>> twoFactor(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(Map.of("enabled", memberService.twoFactorEnabled(apiMemberContext.email(authorization))));
    }

    @PatchMapping("/two-factor")
    public ResponseEntity<Void> updateTwoFactor(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody Map<String, Boolean> request) {
        String email = apiMemberContext.email(authorization);
        Boolean enabled = request.get("enabled");
        if (enabled == null) return ResponseEntity.badRequest().build();
        if (!memberService.updateTwoFactor(email, enabled)) return ResponseEntity.status(401).build();
        return ResponseEntity.noContent().build();
    }
}
