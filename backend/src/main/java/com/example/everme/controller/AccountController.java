package com.example.everme.controller;

import jakarta.validation.Valid;

import com.example.everme.dto.*;
import com.example.everme.common.ApiMemberContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.example.everme.entity.Member;
import com.example.everme.service.MemberService;
import java.util.Map;
import java.util.HashMap;

@RestController
@RequestMapping(value = "/api/me", produces = "application/json")
public class AccountController {

    private final ApiMemberContext apiMemberContext;
    private final MemberService memberService;

    public AccountController(ApiMemberContext apiMemberContext, MemberService memberService) {
        this.apiMemberContext = apiMemberContext;
        this.memberService = memberService;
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
    public ResponseEntity<?> uploadProfileImage(@RequestParam("file") MultipartFile file) {
        return null;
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
}
