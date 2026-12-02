package com.example.everme.controller;

import com.example.everme.dto.*;
import java.util.Map;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.CloneConversationService;
import com.example.everme.service.ConversationAccessService;
import com.example.everme.dto.ApiResponse;
import com.example.everme.entity.Sessions;
import com.example.everme.entity.SessionMessages;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

// 대변인 대화 시작·현재 이력·질문을 연결하고 미이관 기능의 경로는 유지한다.
@RestController
@RequestMapping(value = "/api/viewer/conversations", produces = "application/json")
public class ViewerConversationController {
    private final ApiMemberContext members;
    private final ObjectProvider<CloneConversationService> conversations;
    private final ConversationAccessService access;

    public ViewerConversationController(ApiMemberContext members, ObjectProvider<CloneConversationService> conversations, ConversationAccessService access) {
        this.members = members;
        this.conversations = conversations;
        this.access = access;
    }

    private CloneConversationService service() {
        CloneConversationService service = conversations.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대변인 대화 서비스를 사용할 수 없습니다.");
        return service;
    }



    // 본인 대변인 대화 목록 조회: 지금 이용 권한이 있는 클론과 질문이 있는 대화만 마지막 질문 순으로 반환한다.
    // FR-070
    @GetMapping("")
    public ResponseEntity<ApiResponse> list(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(service().conversations(viewer)));
    }

    // 소유자 이메일로 대변인 세션을 시작한다. 이용자는 인증 회원으로 고정한다.
    @PostMapping("")
    public ResponseEntity<ApiResponse> create(@RequestHeader(value = "Authorization", required = false) String authorization, @Valid @RequestBody ViewerConversationRequest request) {
        String viewer = members.email(authorization);
        if (request.getCloneId() != null) throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "클론 ID 조회는 아직 지원하지 않습니다. 소유자 이메일을 사용해 주세요.");
        access.requireCloneAccess(request.getOwnerEmail(), viewer);
        Sessions session = new Sessions();
        session.setViewerEmail(viewer);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(service().start(request.getOwnerEmail(), session, null)));
    }

    // 본인 대변인 대화 한 건 조회: 이전 대화도 열 수 있다. 지금 권한을 다시 확인하고, 지금 등급보다 높은 등급으로 받은 답변은 가린다.
    // FR-070
    @GetMapping("/{conversationId}")
    public ResponseEntity<ApiResponse> detail(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String viewer = members.email(authorization);
        String owner = access.ownerForViewer(viewer, conversationId);
        int accessLevel = access.requireCloneAccess(owner, viewer);
        Map<String, Object> history = service().history(owner, viewer, conversationId, accessLevel);
        if (!conversationId.toString().equals(String.valueOf(history.get("sessionId")))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "대화를 찾을 수 없습니다.");
        }
        // 화면이 대화 상대 클론을 표시할 수 있도록 서버가 확인한 소유자 이메일을 함께 반환한다.
        Map<String, Object> result = new java.util.LinkedHashMap<>(history);
        result.put("ownerEmail", owner);
        return ResponseEntity.ok(new ApiResponse(result));
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<?> rename(@PathVariable("conversationId") Long conversationId, @RequestBody TitleRequest request) {
        return null;
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<?> deactivate(@PathVariable("conversationId") Long conversationId) {
        return null;
    }

    /** FR-058,060~068,070: 대변인 질문 저장·RAG·응답 생성. 권한 검색·노출 검사·근거 저장은 후속 서비스 내부 작업. */
    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<ApiResponse> send(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @Valid @RequestBody MessageRequest request) {
        String viewer = members.email(authorization);
        String owner = access.ownerForViewer(viewer, conversationId);
        // 질문 시점의 활성 권한 등급으로 검색 범위와 답변 규칙을 정한다.
        int accessLevel = access.requireCloneAccess(owner, viewer);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setUserText(request.getContent());
        return ResponseEntity.ok(new ApiResponse(service().answer(owner, viewer, message, accessLevel)));
    }

    /** FR-013: 응답 스트림 구독 (향후 SSE). */
    @GetMapping("/{conversationId}/messages/{messageId}/events")
    public ResponseEntity<?> events(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    /** FR-018: 응답 생성·음성 출력 중단. */
    @PostMapping("/{conversationId}/messages/{messageId}/stop")
    public ResponseEntity<?> stop(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<?> deleteMessage(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    /** FR-029,070: 대변인 세션 요약. 현재 권한으로 조회 범위를 검사 예정. */
    @GetMapping("/{conversationId}/summary")
    public ResponseEntity<?> summary(@PathVariable("conversationId") Long conversationId) {
        return null;
    }

    // FR-064·069: 답변 근거의 원본 기록을 조회한다. 현재 활성 권한 등급으로 다시 확인해 등급 밖 출처는 가린다.
    @GetMapping("/{conversationId}/messages/{messageId}/evidence")
    public ResponseEntity<?> evidence(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String viewer = members.email(authorization);
        String owner = access.ownerForViewer(viewer, conversationId);
        int accessLevel = access.requireCloneAccess(owner, viewer);
        return ResponseEntity.ok(new ApiResponse(service().evidence(owner, viewer, conversationId, messageId, accessLevel)));
    }

    /** FR-059: 대변인 질문 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech-recognitions", consumes = "multipart/form-data")
    public ResponseEntity<?> recognize(@PathVariable("conversationId") Long conversationId, @RequestParam("file") MultipartFile file) {
        return null;
    }

    /** FR-059: 현재 권한 내 검증된 대변인 답변 음성 조회. */
    @GetMapping("/{conversationId}/messages/{messageId}/audio")
    public ResponseEntity<?> audio(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    // 선택한 클론과 로그인 이용자 사이의 최신 대화 이력을 조회한다.
    @GetMapping("/current")
    public ApiResponse current(@RequestHeader(value = "Authorization", required = false) String authorization, @RequestParam String ownerEmail) {
        String viewer = members.email(authorization);
        int accessLevel = access.requireCloneAccess(ownerEmail, viewer);
        return new ApiResponse(service().history(ownerEmail, viewer, accessLevel));
    }
}
