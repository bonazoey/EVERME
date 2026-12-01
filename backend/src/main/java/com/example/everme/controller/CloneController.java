package com.example.everme.controller;


import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.ApiResponse;
import com.example.everme.service.ConversationAccessService;

/** Clone 기능별 엔드포인트. 이용 가능 클론은 초대 수락으로 받은 활성 권한(access_grants)에서 조회한다. */
@RestController
@RequestMapping(value = "/api", produces = "application/json")
public class CloneController {
    private final ApiMemberContext members;
    private final ConversationAccessService access;

    public CloneController(ApiMemberContext members, ConversationAccessService access) {
        this.members = members;
        this.access = access;
    }

    /** FR-048,055: 클론 요약 프로필·충분성·최근 갱신. */
    @GetMapping("/me/clone")
    public ResponseEntity<?> myClone() {
        return null;
    }

    /** FR-079: 이용 가능한 클론. 권한 수가 많지 않아 전체를 최근 부여순으로 반환한다. */
    @GetMapping("/viewer/clones")
    public ResponseEntity<?> availableClones(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(access.availableClones(viewer)));
    }
}
