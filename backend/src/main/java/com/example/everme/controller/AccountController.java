package com.example.everme.controller;

import jakarta.validation.Valid;

import com.example.everme.dto.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.example.everme.entity.Member;
import com.example.everme.service.JwtService;
import com.example.everme.service.MemberService;
import io.jsonwebtoken.JwtException;
import java.util.Map;
import java.util.HashMap;

/** Account 기능별 엔드포인트 골격. 업무 로직과 계층 주입은 후속 구현한다. */
@RestController
@RequestMapping(value = "/api/me", produces = "application/json")
public class AccountController {

    private final JwtService jwtService;
    private final MemberService memberService;

    public AccountController(JwtService jwtService, MemberService memberService) {
        this.jwtService = jwtService;
        this.memberService = memberService;
    }

    /** FR-006: 내 프로필. */
    @GetMapping("")
    public ResponseEntity<Map<String, Object>> profile(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return ResponseEntity.status(401).build();
        }
        try {
            String email = jwtService.getEmail(authorization.substring(7));
            Member member = memberService.getMember(email);
            if (member == null || !member.isActive()) {
                return ResponseEntity.status(401).build();
            }
            Map<String, Object> profile = new HashMap<>();
            profile.put("name", member.getName());
            profile.put("email", member.getEmail());
            profile.put("birthDate", member.getBirthDate());
            profile.put("nationality", member.getNationality());
            profile.put("phone", member.getPhone());
            profile.put("gender", member.getGender());
            return ResponseEntity.ok(profile);
        } catch (JwtException | IllegalArgumentException exception) {
            return ResponseEntity.status(401).build();
        }
    }

    /** FR-006: 프로필 변경. */
    @PatchMapping("")
    public ResponseEntity<Map<String, Object>> updateProfile(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody ProfileRequest request) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return ResponseEntity.status(401).build();
        try {
            String email = jwtService.getEmail(authorization.substring(7));
            if (!memberService.updateProfile(email, request)) return ResponseEntity.status(401).build();
            return profile(authorization);
        } catch (JwtException | IllegalArgumentException exception) {
            return ResponseEntity.status(401).build();
        }
    }

    /** FR-006: 프로필 이미지 업로드. */
    @PostMapping(value = "/profile-image", consumes = "multipart/form-data")
    public ResponseEntity<?> uploadProfileImage(@RequestParam("file") MultipartFile file) {
        return null;
    }

    /** FR-007: 로그인한 회원을 비활성화한다. */
    @DeleteMapping("")
    public ResponseEntity<Void> withdraw(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return ResponseEntity.status(401).build();
        try {
            String email = jwtService.getEmail(authorization.substring(7));
            if (!memberService.withdraw(email)) return ResponseEntity.status(401).build();
            return ResponseEntity.noContent().build();
        } catch (JwtException | IllegalArgumentException exception) {
            return ResponseEntity.status(401).build();
        }
    }

    private String settingsEmail(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        try {
            String email = jwtService.getEmail(authorization.substring(7));
            Member member = memberService.getMember(email);
            return member != null && member.isActive() ? email : null;
        } catch (JwtException | IllegalArgumentException exception) { return null; }
    }

    @GetMapping("/conversation-settings")
    public ResponseEntity<Map<String, Object>> settings(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = settingsEmail(authorization);
        if (email == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(memberService.getSettings(email));
    }

    @PatchMapping("/conversation-settings")
    public ResponseEntity<Void> updateSettings(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody SettingsRequest request) {
        String email = settingsEmail(authorization);
        if (email == null) return ResponseEntity.status(401).build();
        if (request.getVoice() == null && (request.getPersonalityPrompt() == null || request.getPersonalityPrompt().isBlank())) return ResponseEntity.badRequest().build();
        if (request.getPersonalityPrompt() != null && request.getPersonalityPrompt().isBlank()) return ResponseEntity.badRequest().build();
        memberService.saveSettings(email, request.getVoice(), request.getPersonalityPrompt());
        return ResponseEntity.noContent().build();
    }
}
