package com.example.everme.conversation.controller;

import com.example.everme.exception.ApiException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.common.FileUploadRequest;
import com.example.everme.conversation.dto.MessageRequest;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.conversation.dto.TitleRequest;
import com.example.everme.conversation.dto.ConversationListRequest;
import com.example.everme.conversation.dto.ConversationMessageRequest;
import com.example.everme.conversation.dto.ConversationRequest;
import com.example.everme.conversation.dto.ConversationStreamRequest;
import com.example.everme.conversation.dto.MessageAudioRequest;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.conversation.service.OwnerAudioService;
import com.example.everme.conversation.service.OwnerConversationService;
import com.example.everme.conversation.support.ActiveConversationStream;
import com.example.everme.conversation.support.OwnerSseEvents;

// 대화 관리·스트리밍 메시지 전송을 대화 서비스에 연결한다.
@RestController
@RequestMapping(value = "/api/owner", produces = "application/json")
public class OwnerConversationController {
    private final ApiMemberContext apiMemberContext;
    private final OwnerConversationService conversationService;
    private final OwnerAudioService audioService;

    public OwnerConversationController(ApiMemberContext apiMemberContext, OwnerConversationService conversationService,
            OwnerAudioService audioService) {
        this.apiMemberContext = apiMemberContext;
        this.conversationService = conversationService;
        this.audioService = audioService;
    }

    // 엔티티 식별자는 쿼리 파라미터가 아닌 요청 경로에서만 가져온다.
    @InitBinder
    void bindPathIdentifiers(WebDataBinder binder) {
        binder.setDisallowedFields("conversationId", "messageId");
    }

    @ModelAttribute("messageTarget")
    ConversationMessageRequest messageTarget(@PathVariable Map<String, String> path) {
        ConversationMessageRequest target = new ConversationMessageRequest();
        target.setConversationId(pathIdentifier(path, "conversationId"));
        target.setMessageId(pathIdentifier(path, "messageId"));
        return target;
    }

    @ModelAttribute("conversationTarget")
    ConversationRequest conversationTarget(@PathVariable Map<String, String> path) {
        ConversationRequest target = new ConversationRequest();
        target.setConversationId(pathIdentifier(path, "conversationId"));
        return target;
    }

    @ModelAttribute("audioRequest")
    MessageAudioRequest audioRequest(@PathVariable Map<String, String> path) {
        MessageAudioRequest target = new MessageAudioRequest();
        target.setConversationId(pathIdentifier(path, "conversationId"));
        target.setMessageId(pathIdentifier(path, "messageId"));
        return target;
    }

    @ModelAttribute("streamOptions")
    ConversationStreamRequest streamOptions(@PathVariable Map<String, String> path) {
        ConversationStreamRequest target = new ConversationStreamRequest();
        target.setConversationId(pathIdentifier(path, "conversationId"));
        return target;
    }

    // 인증된 사용자의 실시간 음성 입력 연결을 생성한다.
    @PostMapping(value = "/realtime", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @RequestBody String sdp) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(audioService.connectRealtime(email, sdp));
    }

    // 발급받은 사용자 본인의 실시간 음성 연결을 종료한다.
    @DeleteMapping("/realtime/{id}")
    public ResponseEntity<Void> disconnectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("id") UUID id) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        audioService.disconnectRealtime(email, id);
        return ResponseEntity.noContent().build();
    }

    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("")
    public ResponseEntity<List<QueryResponse.Session>> list(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationListRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        int page = request.getPage();
        int size = request.getSize();
        if (page < 0 || size < 1 || size > 100) {
            throw ApiException.badRequest("페이지 범위를 확인해 주세요.");
        }
        List<QueryResponse.Session> sessions = conversationService.getConversations(email);
        int from = (int) Math.min((long) page * size, sessions.size());
        int to = (int) Math.min((long) from + size, sessions.size());
        return ResponseEntity.ok(sessions.subList(from, to));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> createStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("streamOptions") ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return stream(email, options, request);
    }

    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> sendStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("streamOptions") ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return stream(email, options, request);
    }

    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> stopStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID requestId) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        if (!conversationService.cancelReplyGeneration(email, requestId)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("/{conversationId}")
    public ResponseEntity<QueryResponse.Detail> detail(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Sessions session = sessionEntity(conversationId);
        QueryResponse.Detail detail = QueryResponse.Detail.from(conversationService.getConversation(email, session));
        return ResponseEntity.ok(detail);
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> rename(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("conversationTarget") ConversationRequest target,
            @Valid @RequestBody TitleRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Sessions session = new Sessions();
        session.setSessionId(target.getConversationId());
        session.setTopic(request.getTitle());
        conversationService.rename(email, session);
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivate(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        conversationService.deactivate(apiMemberContext.requireAuthenticatedEmail(authorization), sessionEntity(conversationId));
        return ResponseEntity.noContent().build();
    }

    /** FR-013: 저장된 답변을 SSE로 전송한다. 생성 중 실시간 조각은 메시지 전송 스트림에서 받는다. */
    @GetMapping(value = "/{conversationId}/messages/{messageId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("messageTarget") ConversationMessageRequest target) {
        String answer = conversationService.getAssistantText(apiMemberContext.requireAuthenticatedEmail(authorization), messageEntity(target));
        SseEmitter emitter = new SseEmitter(30_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event().name("delta").data(Map.of("text", answer)));
                emitter.send(SseEmitter.event().name("done").data(Map.of("messageId", target.getMessageId())));
                emitter.complete();
            } catch (Exception failure) {
                emitter.completeWithError(failure);
            }
        });
        return emitter;
    }

    /** FR-018: 응답 생성·음성 출력 중단. */
    @PostMapping("/{conversationId}/messages/{messageId}/stop")
    public ResponseEntity<Void> stop(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("messageTarget") ConversationMessageRequest target) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        SessionMessages message = messageEntity(target);
        conversationService.getAssistantText(email, message);
        audioService.cancelAudioGeneration(email, message);
        return ResponseEntity.noContent().build();
    }

    /** FR-026: 자신의 원문 발언 정정. */
    @PatchMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<QueryResponse.Detail> correct(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("messageTarget") ConversationMessageRequest target,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        SessionMessages message = new SessionMessages();
        message.setSessionId(target.getConversationId());
        message.setId(target.getMessageId());
        message.setUserText(request.getContent());
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService.correctMessage(email, message)));
    }

    // 저장된 본인 발언으로 AI 답변을 재생성하고 갱신된 대화를 반환한다.
    @PostMapping("/{conversationId}/messages/{messageId}/regenerate")
    public ResponseEntity<QueryResponse.Detail> regenerateReply(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("messageTarget") ConversationMessageRequest target) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        SessionMessages message = messageEntity(target);
        QueryResponse.Detail detail = QueryResponse.Detail.from(conversationService.regenerateMessage(email, message));
        return ResponseEntity.ok(detail);
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("messageTarget") ConversationMessageRequest target) {
        boolean deleted = conversationService.deactivateMessage(apiMemberContext.requireAuthenticatedEmail(authorization),
                messageEntity(target));
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    /** 첫 메시지 작성 전 인증된 사용자의 음성을 인식한다. 대화는 생성하지 않는다. */
    @PostMapping(value = "/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognizeBeforeConversation(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute FileUploadRequest request) {
        apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(Map.of("text", audioService.transcribeAudio(request.getFile())));
    }

    /** FR-010,012,020: 사용자 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> transcribeConversationAudio(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @ModelAttribute FileUploadRequest request) {
        conversationService.requireConversation(apiMemberContext.requireAuthenticatedEmail(authorization), sessionEntity(conversationId));
        return ResponseEntity.ok(Map.of("text", audioService.transcribeAudio(request.getFile())));
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. */
    // 선택한 목소리의 인사말을 미리 듣는다.
    @GetMapping(value = "/voices/{voice}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> previewVoice(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("voice") String voice) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .cacheControl(CacheControl.noStore()).body(audioService.getVoicePreview(email, voice));
    }

    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = "audio/wav")
    public ResponseEntity<byte[]> audio(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute("audioRequest") MessageAudioRequest request) {
        String email = apiMemberContext.requireAuthenticatedEmail(authorization);
        Integer segment = request.getSegment();
        SessionMessages message = messageEntity(request);
        String answer = conversationService.getAssistantText(email, message);
        List<String> segments = segment == null ? List.of(answer) : audioService.splitAnswerIntoAudioSegments(answer);
        if (segment != null && (segment < 0 || segment >= segments.size())) {
            throw ApiException.badRequest("음성 구간을 확인해 주세요.");
        }
        message.setAssistantText(segment == null ? answer : segments.get(segment));
        byte[] wav = audioService.getOrGenerateAnswerAudio(email, message);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .header("X-Audio-Segments", Integer.toString(segment == null ? 1 : segments.size()))
                .header("Cache-Control", "private, no-store").body(wav);
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<?> getSuggestedTopics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(conversationService.getSuggestedQuestions(apiMemberContext.requireAuthenticatedEmail(authorization)));
    }

    // HTTP 경로 DTO에서 서비스에 전달할 메시지 식별자를 구성한다.
    private SessionMessages messageEntity(ConversationMessageRequest request) {
        SessionMessages message = new SessionMessages();
        message.setSessionId(request.getConversationId());
        message.setId(request.getMessageId());
        return message;
    }

    // 서비스에 전달할 대화방 식별자를 구성한다.
    private Sessions sessionEntity(Long conversationId) {
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        return session;
    }

    // 숫자가 아닌 경로 ID는 잘못된 요청으로 처리한다.
    private Long pathIdentifier(Map<String, String> path, String name) {
        String value = path.get(name);
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    // 요청 DTO를 엔티티로 변환하고 HTTP 연결 종료를 서비스 작업 취소에 연결한다.
    private ResponseEntity<SseEmitter> stream(String email, ConversationStreamRequest options, MessageRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        SessionMessages message = new SessionMessages();
        message.setSessionId(options.getConversationId());
        message.setUserText(request.getContent());
        ActiveConversationStream active = conversationService.startReplyStream(email, options.getRequestId(), message,
                request.getSelectedQuestion(), options.getVoice(), new OwnerSseEvents(emitter));
        emitter.onTimeout(active::cancel);
        emitter.onError(failure -> active.cancel());
        emitter.onCompletion(active::cancel);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache, no-transform")
                .body(emitter);
    }
}
