package com.example.everme.access.controller;

import com.example.everme.access.dto.InvitationRequest;
import com.example.everme.access.dto.InvitationResponseRequest;
import com.example.everme.common.ApiResponse;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.access.service.InvitationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

// 정보이용자 초대 발송·받은 초대 조회·수락/거절. 인증 회원은 JWT로만 결정한다.
@RestController
@RequestMapping(value = "/api/invitation", produces = "application/json")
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
    @PostMapping("")
    public ResponseEntity<?> sendInvitation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody InvitationRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(
                service().sendInvitation(owner, request.getEmail(), request.getMaxAccessLevel(), request.getGroupId())));
    }

    /** FR-073: 받은 초대 목록. 수가 많지 않아 전체를 최신순으로 반환한다. */
    @GetMapping("/viewer")
    public ResponseEntity<?> getReceivedInvitations(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().getReceivedInvitations(viewer)));
    }

    /** FR-073: 초대 수락 또는 거절. */
    @PatchMapping("/viewer/{invitationId}")
    public ResponseEntity<?> respondToInvitation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("invitationId") Long invitationId, @Valid @RequestBody InvitationResponseRequest request) {
        String viewer = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().respondToInvitation(viewer, invitationId, request.getDecision())));
    }
}
