package com.example.everme.controller;

import com.example.everme.dto.*;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.Sessions;
import com.example.everme.entity.SessionMessages;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

// 사용자 대화 조회·메시지 전송을 연결하고 미이관 기능의 기존 경로는 유지한다.
@RestController
@RequestMapping(value = "/api/owner/conversations", produces = "application/json")
public class OwnerConversationController {
    
    private final ApiMemberContext members;
    private final ObjectProvider<OwnerConversationService> conversations;

    public OwnerConversationController(ApiMemberContext members, ObjectProvider<OwnerConversationService> conversations) {
        this.members = members;
        this.conversations = conversations;
    }

    private OwnerConversationService service() {
        OwnerConversationService service = conversations.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대화 서비스를 사용할 수 없습니다.");
        return service;
    }


    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("")
    public ResponseEntity<java.util.List<QueryResponse.Session>> list(@RequestHeader(value = "Authorization", required = false) String authorization, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        String email = members.email(authorization);
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("페이지 범위를 확인해 주세요.");
        return ResponseEntity.ok(service().batches(email).stream().skip((long) page * size).limit(size).toList());
    }

    /** FR-022: 본인 대화 생성. 서버가 kind=personal과 인증 참여자를 결정한다. */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String authorization, @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        Sessions session = new Sessions();
        SessionMessages message = new SessionMessages();
        message.setUserText(request.getContent());
        return ResponseEntity.status(HttpStatus.CREATED).body(QueryResponse.Detail.from(service().message(email, session, message)));
    }

    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("/{conversationId}")
    public ResponseEntity<QueryResponse.Detail> detail(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String email = members.email(authorization);
        return ResponseEntity.ok(QueryResponse.Detail.from(service().batch(email, conversationId)));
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

    /** FR-009,014~016,021: 사용자 메시지 저장·AI 대화. 정보 추출·ETL 예약은 후속 서비스 내부 작업. */
    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<QueryResponse.Detail> send(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setUserText(request.getContent());
        return ResponseEntity.ok(QueryResponse.Detail.from(service().message(email, session, message)));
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

    /** FR-026: 자신의 원문 발언 정정. */
    @PatchMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<?> correct(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId, @RequestBody MessageRequest request) {
        return null;
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<?> deleteMessage(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    /** FR-029: 세션 요약. */
    @GetMapping("/{conversationId}/summary")
    public ResponseEntity<?> summary(@PathVariable("conversationId") Long conversationId) {
        return null;
    }

    /** FR-010,012,020: 사용자 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech-recognitions", consumes = "multipart/form-data")
    public ResponseEntity<?> recognize(@PathVariable("conversationId") Long conversationId, @RequestParam("file") MultipartFile file) {
        return null;
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. */
    @GetMapping("/{conversationId}/messages/{messageId}/audio")
    public ResponseEntity<?> audio(@PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return null;
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<?> topics() {
        return null;
    }
}
