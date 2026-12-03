package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.*;
import com.example.everme.service.AccessService;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

// 정보이용자 관리
@RestController
@RequestMapping(value = "/api/access", produces = "application/json")
public class AccessController {
    private final ApiMemberContext members;
    private final ObjectProvider<AccessService> access;

    public AccessController(ApiMemberContext members, ObjectProvider<AccessService> access) {
        this.members = members;
        this.access = access;
    }

    private AccessService service() {
        AccessService service = access.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "정보이용자 관리 서비스를 사용할 수 없습니다.");
        return service;
    }

    // 정보이용자 목록 조회: 이용 중 권한과 아직 수락되지 않은 초대를 이메일당 한 행으로 반환한다. 삭제(철회)한 이용자는 빠진다.
    // FR-071, 074, 075
    @GetMapping("/members")
    public ResponseEntity<?> members(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        String owner = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().members(owner, page, size)));
    }

    // 개별 최대 접근 등급 변경: 목록의 id와 kind(grant·invitation)로 대상을 지정한다.
    // FR-074, 075, 077-05
    @PatchMapping("/members/{memberId}/access")
    public ResponseEntity<?> changeAccess(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("memberId") Long memberId, @RequestParam(defaultValue = "grant") String kind,
            @RequestBody AccessRequest request) {
        String owner = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().changeAccess(owner, kind, memberId, request.getMaxAccessLevel())));
    }

    // 정보이용자 삭제: 이용 권한은 철회하고, 응답 전 초대는 취소한다.
    // FR-076
    @DeleteMapping("/members/{memberId}")
    public ResponseEntity<?> revoke(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("memberId") Long memberId, @RequestParam(defaultValue = "grant") String kind) {
        String owner = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().revoke(owner, kind, memberId)));
    }

    /** FR-074-01: 그룹 조회. */
    @GetMapping("/groups")
    public ResponseEntity<?> groups(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        String owner = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().groups(owner, page, size)));
    }

    /** FR-074-01: 그룹 생성. */
    @PostMapping("/groups")
    public ResponseEntity<?> createGroup(@RequestBody GroupRequest request) {
        return null;
    }

    /** FR-074-01: 그룹 이름 변경. */
    @PatchMapping("/groups/{groupId}")
    public ResponseEntity<?> renameGroup(@PathVariable("groupId") UUID groupId, @RequestBody GroupRequest request) {
        return null;
    }

    /** FR-074-01: 그룹 해제. */
    @DeleteMapping("/groups/{groupId}")
    public ResponseEntity<?> deleteGroup(@PathVariable("groupId") UUID groupId) {
        return null;
    }

    /** FR-074-01: 그룹 이동 또는 해제. */
    @PutMapping("/members/{memberId}/group")
    public ResponseEntity<?> moveMember(@PathVariable("memberId") UUID memberId, @RequestBody MembershipRequest request) {
        return null;
    }

    // 그룹 접근 범위 변경: 범위를 넘는 그룹원만 그룹 범위로 낮춘다. 이후 그룹원은 이 범위보다 높게 설정할 수 없다.
    // FR-074-01, 075
    @PatchMapping("/groups/{groupId}/access")
    public ResponseEntity<?> groupAccess(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("groupId") Long groupId, @RequestBody AccessRequest request) {
        String owner = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().changeGroupAccess(owner, groupId, request.getMaxAccessLevel())));
    }

    /** FR-078: 클론 접근·이용 이력. */
    @GetMapping("/clone/access-history")
    public ResponseEntity<?> accessHistory(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return null;
    }
}

