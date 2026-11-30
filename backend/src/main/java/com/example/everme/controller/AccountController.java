package com.example.everme.controller;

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
    public ResponseEntity<?> profile(@RequestHeader(value = "Authorization", required = false) String authorization) {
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
    public ResponseEntity<?> updateProfile(@RequestBody ProfileRequest request) {
        return null;
    }

    /** FR-006: 프로필 이미지 업로드. */
    @PostMapping(value = "/profile-image", consumes = "multipart/form-data")
    public ResponseEntity<?> uploadProfileImage(@RequestParam("file") MultipartFile file) {
        return null;
    }

    /** FR-007; NFR-013: 회원탈퇴 및 논리 비활성화. 동의 철회는 탈퇴 시에만 처리한다. */
    @DeleteMapping("")
    public ResponseEntity<?> withdraw() {
        return null;
    }

    /** FR-019: 대화 설정. */
    @GetMapping("/conversation-settings")
    public ResponseEntity<?> settings() {
        return null;
    }

    /** FR-019: 음성 종류 변경. */
    @PatchMapping("/conversation-settings")
    public ResponseEntity<?> updateSettings(@RequestBody SettingsRequest request) {
        return null;
    }
}

