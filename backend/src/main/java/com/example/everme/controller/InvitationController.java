package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.*;
import com.example.everme.service.InvitationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

// 정보이용자 초대 발송·받은 초대 조회·수락/거절. 인증 회원은 JWT로만 결정한다.
@RestController
@RequestMapping(value = "/api", produces = "application/json")
public class InvitationController {
    private final ApiMemberContext members;
    private final ObjectProvider<InvitationService> invitations;

    public InvitationController(ApiMemberContext members, ObjectProvider<InvitationService> invitations) {
        this.members = members;
        this.invitations = invitations;
    }

    private InvitationService service() {
        InvitationService service = invitations.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "초대 서비스를 사용할 수 없습니다.");
        return service;
    }

    /** FR-071,072: 초대를 통한 정보이용자 등록. */
    @PostMapping("/me/invitations")
    public ResponseEntity<?> invite(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody InvitationRequest request) {
        String owner = members.email(authorization);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(
                service().invite(owner, request.getEmail(), request.getMaxAccessLevel(), request.getGroupId())));
    }

    /** FR-073: 받은 초대 목록. 수가 많지 않아 전체를 최신순으로 반환한다. */
    @GetMapping("/viewer/invitations")
    public ResponseEntity<?> invitations(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().received(viewer)));
    }

    /** FR-073: 초대 수락 또는 거절. */
    @PatchMapping("/viewer/invitations/{invitationId}")
    public ResponseEntity<?> respond(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("invitationId") Long invitationId, @Valid @RequestBody InvitationResponseRequest request) {
        String viewer = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().respond(viewer, invitationId, request.getDecision())));
    }
}
