package com.example.everme.access.controller;

import com.example.everme.access.dto.AccessChangesRequest;
import com.example.everme.access.dto.AccessRequest;
import com.example.everme.access.dto.GroupRequest;
import com.example.everme.access.dto.MembershipRequest;
import com.example.everme.common.ApiResponse;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.access.service.AccessHistoryService;
import com.example.everme.access.service.AccessService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

// 정보이용자 관리
@RestController
@RequestMapping(value = "/api/access", produces = "application/json")
public class AccessController {
    private final ApiMemberContext members;
    private final ObjectProvider<AccessService> access;
    private final AccessHistoryService accessHistory;

    public AccessController(ApiMemberContext members, ObjectProvider<AccessService> access, AccessHistoryService accessHistory) {
        this.members = members;
        this.access = access;
        this.accessHistory = accessHistory;
    }

    private AccessService service() {
        AccessService service = access.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "정보이용자 관리 서비스를 사용할 수 없습니다.");
        return service;
    }

    // 정보이용자 목록 조회: 이용 중 권한과 아직 수락되지 않은 초대를 이메일당 한 행으로 반환한다. 삭제(철회)한 이용자는 빠진다.
    // FR-071, 074, 075
    @GetMapping("/members")
    public ResponseEntity<?> getMembers(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(name = "page", defaultValue = "0") int page, @RequestParam(name = "size", defaultValue = "20") int size) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().getMembers(owner, page, size)));
    }

    // 개별 최대 접근 등급 변경: 목록의 id와 kind(grant·invitation)로 대상을 지정한다.
    // FR-074, 075, 077-05
    @PatchMapping("/members/{memberId}/level")
    public ResponseEntity<?> updateMemberAccessLevel(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("memberId") Long memberId, @RequestParam(name = "kind", defaultValue = "grant") String kind,
            @RequestBody AccessRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().updateMemberAccessLevel(owner, kind, memberId, request.getMaxAccessLevel())));
    }

    // 정보이용자 삭제: 이용 권한은 철회하고, 응답 전 초대는 취소한다.
    // FR-076
    @DeleteMapping("/members/{memberId}")
    public ResponseEntity<?> revokeMemberAccess(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("memberId") Long memberId, @RequestParam(name = "kind", defaultValue = "grant") String kind) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().revokeMemberAccess(owner, kind, memberId)));
    }

    /** FR-074-01: 그룹 조회. */
    @GetMapping("/groups")
    public ResponseEntity<?> getGroups(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(name = "page", defaultValue = "0") int page, @RequestParam(name = "size", defaultValue = "20") int size) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().getGroups(owner, page, size)));
    }

    // 변경사항 일괄 저장: 화면에서 모아 둔 그룹 삭제·추가·이름·범위 변경과 이용자 그룹 이동·등급 변경을 한 트랜잭션으로 저장한다.
    // 하나라도 실패하면 아무것도 저장하지 않는다. 새 그룹은 tempId로 만들고 이용자는 groupTempId로 가리킨다.
    // FR-074, 074-01, 075
    @PostMapping("/changes")
    public ResponseEntity<?> saveAccessChanges(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody AccessChangesRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().saveAccessChanges(owner, request)));
    }

    // 그룹 만들기: 새 그룹의 접근 범위는 L1이다. 이름이 겹치면 409.
    // FR-074-01
    @PostMapping("/groups")
    public ResponseEntity<?> createGroup(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody GroupRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(service().createGroup(owner, request.getName())));
    }

    // 그룹 이름 변경: 그룹 범위와 그룹원은 그대로다. 이름이 겹치면 409.
    // FR-074-01
    @PatchMapping("/groups/{groupId}")
    public ResponseEntity<?> renameGroup(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("groupId") Long groupId, @RequestBody GroupRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().renameGroup(owner, groupId, request.getName())));
    }

    // 그룹 삭제(해제): 그룹원과 수락 전 초대는 미분류로 옮기고, 개인 등급과 클론 이용 권한은 유지한다.
    // FR-074-01
    @DeleteMapping("/groups/{groupId}")
    public ResponseEntity<?> deleteGroup(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("groupId") Long groupId) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().deleteGroup(owner, groupId)));
    }

    // 그룹 이동 또는 해제: 목록의 id와 kind(grant·invitation)로 대상을 지정하고, groupId가 null이면 그룹에서 뺀다.
    // 개인 등급이 옮길 그룹의 접근 범위를 넘으면 400.
    // FR-074-01
    @PutMapping("/members/{memberId}/group")
    public ResponseEntity<?> moveMember(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("memberId") Long memberId, @RequestParam(name = "kind", defaultValue = "grant") String kind,
            @RequestBody MembershipRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().moveMember(owner, kind, memberId, request.getGroupId())));
    }

    // 그룹 접근 범위 변경: 범위를 넘는 그룹원만 그룹 범위로 낮춘다. 이후 그룹원은 이 범위보다 높게 설정할 수 없다.
    // FR-074-01, 075
    @PatchMapping("/groups/{groupId}/level")
    public ResponseEntity<?> updateGroupAccessLevel(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("groupId") Long groupId, @RequestBody AccessRequest request) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(service().updateGroupAccessLevel(owner, groupId, request.getMaxAccessLevel())));
    }

    // 내 클론 접근·이용 이력 조회: 정보이용자의 대화 시작·질문·근거 조회·음성 이용과 거부 내역을 최신순으로 반환한다.
    // viewerEmail을 주면 그 정보이용자의 기록만 반환한다(소유자 본인 클론 범위 안에서만).
    // hideRoutine=true면 허용된 대화 시작·근거 조회를 빼고 질문·음성 이용과 거부 기록만 반환한다.
    // FR-078
    @GetMapping("/history")
    public ResponseEntity<?> getAccessHistory(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(name = "viewerEmail", required = false) String viewerEmail, @RequestParam(name = "hideRoutine", defaultValue = "false") boolean hideRoutine,
            @RequestParam(name = "page", defaultValue = "0") int page, @RequestParam(name = "size", defaultValue = "20") int size) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(accessHistory.getAccessHistory(owner, viewerEmail, hideRoutine, page, size)));
    }

    // 정보이용자별 최근 접근 조회: 정보이용자마다 가장 최근 접근 한 건과 전체 접근 횟수를 최근 접근순으로 반환한다.
    // FR-078
    @GetMapping("/history/viewers")
    public ResponseEntity<?> getAccessViewers(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(name = "page", defaultValue = "0") int page, @RequestParam(name = "size", defaultValue = "20") int size) {
        String owner = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(accessHistory.getAccessViewers(owner, page, size)));
    }
}

