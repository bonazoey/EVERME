package com.example.everme.controller;

import java.util.List;
import java.util.Map;

import com.example.everme.dto.MessageRequest;
import com.example.everme.dto.TitleRequest;
import com.example.everme.dto.FileUploadRequest;
import com.example.everme.dto.owner.ConversationListRequest;
import com.example.everme.dto.owner.ConversationStreamRequest;
import com.example.everme.dto.owner.MessageAudioRequest;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerDialogueService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.OwnerAudioService;
import com.example.everme.service.OwnerRealtimeService;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.Sessions;
import com.example.everme.entity.SessionMessages;
import com.example.everme.support.ActiveConversationStream;
import com.example.everme.support.OwnerSseEvents;
import com.example.everme.service.OwnerConversationStreamService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;

// 대화 관리는 대화 서비스에, 메시지 전송과 후속 분석은 대화 조율 서비스에 연결한다.
@RestController
@Profile("!clone-lab")
@RequestMapping(value = "/owner", produces = "application/json")
public class OwnerConversationController {
    private final ApiMemberContext members;
    private final OwnerConversationService conversationService;
    private final OwnerDialogueService dialogueService;
    private final OwnerAudioService audioService;
    private final OwnerRealtimeService realtimeService;
    private final OwnerConversationStreamService streamService;

    public OwnerConversationController(ApiMemberContext members, OwnerConversationService conversationService,
            OwnerDialogueService dialogueService, OwnerAudioService audioService, OwnerRealtimeService realtimeService,
            OwnerConversationStreamService streamService) {
        this.members = members;
        this.conversationService = conversationService;
        this.dialogueService = dialogueService;
        this.audioService = audioService;
        this.realtimeService = realtimeService;
        this.streamService = streamService;
    }

    // 인증된 사용자의 실시간 음성 입력 연결을 생성한다.
    @PostMapping(value = "/realtime", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @RequestBody String sdp) {
        String email = members.email(authorization);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(realtimeService.connect(email, sdp));
    }

    // 발급받은 사용자 본인의 실시간 음성 연결을 종료한다.
    @DeleteMapping("/realtime/{id}")
    public ResponseEntity<Void> disconnectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("id") UUID id) {
        String email = members.email(authorization);
        realtimeService.disconnect(email, id);
        return ResponseEntity.noContent().build();
    }



    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("")
    public ResponseEntity<List<QueryResponse.Session>> list(@RequestHeader(value = "Authorization", required = false) String authorization,
            @ModelAttribute ConversationListRequest request) {
        String email = members.email(authorization);
        int page = request.getPage(), size = request.getSize();
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("페이지 범위를 확인해 주세요.");
        List<QueryResponse.Session> sessions = conversationService.batches(email);
        int from = (int) Math.min((long) page * size, sessions.size());
        int to = (int) Math.min((long) from + size, sessions.size());
        return ResponseEntity.ok(sessions.subList(from, to));
    }

    /** FR-022: 본인 대화 생성. 서버가 kind=personal과 인증 참여자를 결정한다. */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String authorization, @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        return ResponseEntity.status(HttpStatus.CREATED).body(QueryResponse.Detail.from(
                dialogueService.create(email, request.getContent(), request.getSelectedQuestion(), null, () -> false)));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> createStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        return stream(email, null, request.getContent(), request.getSelectedQuestion(),
                options.getRequestId(), options.getVoice());
    }

    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> sendStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        return stream(email, conversationId, request.getContent(), request.getSelectedQuestion(),
                options.getRequestId(), options.getVoice());
    }

    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> stopStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID requestId) {
        String email = members.email(authorization);
        if (!streamService.stop(email, requestId)) return ResponseEntity.notFound().build();
        return ResponseEntity.noContent().build();
    }

    // 내부 요청 모델을 구성하고 HTTP 연결 종료를 서비스 작업 취소에 연결한다.
    private ResponseEntity<SseEmitter> stream(String email, Long conversationId, String content, String selectedQuestion, UUID requestId, boolean voice) {
        SseEmitter emitter = new SseEmitter(180_000L);
        ActiveConversationStream active;
        if (conversationId == null) {
            active = streamService.startNew(email, requestId, content, selectedQuestion, voice, new OwnerSseEvents(emitter));
        } else {
            SessionMessages message = new SessionMessages();
            message.setSessionId(conversationId);
            message.setUserText(content);
            active = streamService.start(email, requestId, message, selectedQuestion, voice, new OwnerSseEvents(emitter));
        }
        emitter.onTimeout(active::cancel);
        emitter.onError(failure -> active.cancel());
        emitter.onCompletion(active::cancel);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache, no-transform")
                .body(emitter);
    }

    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("/{conversationId}")
    public ResponseEntity<QueryResponse.Detail> detail(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String email = members.email(authorization);
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService.batch(email, conversationId)));
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> rename(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @RequestBody TitleRequest request) {
        String email = members.email(authorization);
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        session.setTopic(request.getTitle());
        conversationService.rename(email, session);
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivate(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        conversationService.deactivate(members.email(authorization), conversationId);
        return ResponseEntity.noContent().build();
    }

    /** FR-009,014~016,021: 사용자 메시지 저장·AI 대화. 정보 추출·ETL 예약은 후속 서비스 내부 작업. */
    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<QueryResponse.Detail> send(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setUserText(request.getContent());
        return ResponseEntity.ok(QueryResponse.Detail.from(
                dialogueService.message(email, message, request.getSelectedQuestion(), null, () -> false)));
    }

    /** FR-013: 저장된 답변을 SSE로 전송한다. 생성 중 실시간 조각은 메시지 전송 스트림에서 받는다. */
    @GetMapping(value = "/{conversationId}/messages/{messageId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String answer = conversationService.assistantText(members.email(authorization), conversationId, messageId);
        SseEmitter emitter = new SseEmitter(30_000L);
        Thread.ofVirtual().start(() -> {
            try {
                emitter.send(SseEmitter.event().name("delta").data(Map.of("text", answer)));
                emitter.send(SseEmitter.event().name("done").data(Map.of("messageId", messageId)));
                emitter.complete();
            } catch (Exception failure) {
                emitter.completeWithError(failure);
            }
        });
        return emitter;
    }

    /** FR-018: 응답 생성·음성 출력 중단. */
    @PostMapping("/{conversationId}/messages/{messageId}/stop")
    public ResponseEntity<Void> stop(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String email = members.email(authorization);
        conversationService.assistantText(email, conversationId, messageId);
        audioService.stop(email, conversationId, messageId);
        return ResponseEntity.noContent().build();
    }

    /** FR-026: 자신의 원문 발언 정정. */
    @PatchMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<QueryResponse.Detail> correct(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setId(messageId);
        message.setUserText(request.getContent());
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService.correctMessage(email, message)));
    }

    // 저장된 본인 발언으로 AI 답변을 재생성하고 갱신된 대화를 반환한다.
    @PostMapping("/{conversationId}/messages/{messageId}/regenerate")
    public ResponseEntity<QueryResponse.Detail> regenerate(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return ResponseEntity.ok(QueryResponse.Detail.from(
                conversationService.regenerateMessage(members.email(authorization), conversationId, messageId)));
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        boolean deleted = conversationService.deactivateMessage(members.email(authorization), conversationId, messageId);
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    /** 첫 메시지 작성 전 인증된 사용자의 음성을 인식한다. 대화는 생성하지 않는다. */
    @PostMapping(value = "/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognizeBeforeConversation(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute FileUploadRequest request) {
        members.email(authorization);
        return ResponseEntity.ok(Map.of("text", audioService.recognize(request.getFile())));
    }

    /** FR-010,012,020: 사용자 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognize(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @ModelAttribute FileUploadRequest request) {
        conversationService.requireConversation(members.email(authorization), conversationId);
        return ResponseEntity.ok(Map.of("text", audioService.recognize(request.getFile())));
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. */
    // 선택한 목소리의 인사말을 미리 듣는다.
    @GetMapping(value = "/voices/{voice}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> previewVoice(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("voice") String voice) {
        String email = members.email(authorization);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .cacheControl(CacheControl.noStore()).body(audioService.preview(email, voice));
    }

    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = "audio/wav")
    public ResponseEntity<byte[]> audio(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @ModelAttribute MessageAudioRequest request) {
        String email = members.email(authorization);
        Integer segment = request.getSegment();
        String answer = conversationService.assistantText(email, conversationId, messageId);
        List<String> segments = segment == null ? List.of(answer) : audioService.audioSegments(answer);
        if (segment != null && (segment < 0 || segment >= segments.size()))
            throw new IllegalArgumentException("음성 구간을 확인해 주세요.");
        byte[] wav = audioService.audio(email, conversationId, messageId,
                segment == null ? answer : segments.get(segment));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .header("X-Audio-Segments", Integer.toString(segment == null ? 1 : segments.size()))
                .header("Cache-Control", "private, no-store").body(wav);
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<List<String>> topics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(conversationService.conversationStarters(members.email(authorization)));
    }
}
