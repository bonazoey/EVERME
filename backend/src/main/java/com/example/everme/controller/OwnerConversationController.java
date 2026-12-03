package com.example.everme.controller;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import com.example.everme.dto.*;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerDialogueService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.OwnerAudioService;
import com.example.everme.service.OwnerRealtimeService;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.Sessions;
import com.example.everme.entity.SessionMessages;
import com.example.everme.support.ActiveConversationStream;
import jakarta.validation.Valid;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

// 대화 관리는 대화 서비스에, 메시지 전송과 후속 분석은 대화 조율 서비스에 연결한다.
@RestController
@RequestMapping(value = "/api/owner/conversations", produces = "application/json")
public class OwnerConversationController {
    private final ApiMemberContext members;
    private final ObjectProvider<OwnerConversationService> conversationProvider;
    private final ObjectProvider<OwnerDialogueService> dialogueProvider;
    private final ObjectProvider<OwnerAudioService> audioProvider;
    private final ObjectProvider<OwnerRealtimeService> realtimeProvider;
    private final ConcurrentHashMap<UUID, ActiveConversationStream> activeStreams = new ConcurrentHashMap<>();

    public OwnerConversationController(ApiMemberContext members, ObjectProvider<OwnerConversationService> conversationProvider,
            ObjectProvider<OwnerDialogueService> dialogueProvider,
            ObjectProvider<OwnerAudioService> audioProvider, ObjectProvider<OwnerRealtimeService> realtimeProvider) {
        this.members = members;
        this.conversationProvider = conversationProvider;
        this.dialogueProvider = dialogueProvider;
        this.audioProvider = audioProvider;
        this.realtimeProvider = realtimeProvider;
    }

    private OwnerConversationService conversationService() {
        OwnerConversationService service = conversationProvider.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대화 서비스를 사용할 수 없습니다.");
        return service;
    }

    private OwnerDialogueService dialogueService() {
        OwnerDialogueService service = dialogueProvider.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대화 서비스를 사용할 수 없습니다.");
        return service;
    }

    private OwnerAudioService audioService() {
        OwnerAudioService service = audioProvider.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "음성 서비스를 사용할 수 없습니다.");
        return service;
    }

    private OwnerRealtimeService realtimeService() {
        OwnerRealtimeService service = realtimeProvider.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "음성 서비스를 사용할 수 없습니다.");
        return service;
    }

    // 인증된 사용자의 실시간 음성 입력 연결을 생성한다.
    @PostMapping(value = "/realtime", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @RequestBody String sdp) {
        String email = members.email(authorization);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(realtimeService().connect(email, sdp));
    }

    // 발급받은 사용자 본인의 실시간 음성 연결을 종료한다.
    @DeleteMapping("/realtime/{id}")
    public ResponseEntity<Void> disconnectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("id") UUID id) {
        String email = members.email(authorization);
        realtimeService().disconnect(email, id);
        return ResponseEntity.noContent().build();
    }



    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("")
    public ResponseEntity<List<QueryResponse.Session>> list(@RequestHeader(value = "Authorization", required = false) String authorization, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        String email = members.email(authorization);
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("페이지 범위를 확인해 주세요.");
        List<QueryResponse.Session> sessions = conversationService().batches(email);
        int from = (int) Math.min((long) page * size, sessions.size());
        int to = (int) Math.min((long) from + size, sessions.size());
        return ResponseEntity.ok(sessions.subList(from, to));
    }

    /** FR-022: 본인 대화 생성. 서버가 kind=personal과 인증 참여자를 결정한다. */
    @PostMapping("")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String authorization, @Valid @RequestBody MessageRequest request) {
        String email = members.email(authorization);
        Sessions session = new Sessions();
        SessionMessages message = new SessionMessages();
        message.setUserText(request.getContent());
        return ResponseEntity.status(HttpStatus.CREATED).body(QueryResponse.Detail.from(
                dialogueService().message(email, session, message, request.getSelectedQuestion(), null, () -> false)));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter createStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam UUID requestId, @Valid @RequestBody MessageRequest request) {
        return stream(members.email(authorization), null, request.getContent(), request.getSelectedQuestion(), requestId);
    }

    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @RequestParam UUID requestId,
            @Valid @RequestBody MessageRequest request) {
        return stream(members.email(authorization), conversationId, request.getContent(), request.getSelectedQuestion(), requestId);
    }

    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> stopStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID requestId) {
        String email = members.email(authorization);
        ActiveConversationStream active = activeStreams.get(requestId);
        if (active == null || !active.getEmail().equals(email)) return ResponseEntity.notFound().build();
        active.cancel();
        return ResponseEntity.noContent().build();
    }

    private SseEmitter stream(String email, Long conversationId, String content, String selectedQuestion, UUID requestId) {
        SseEmitter emitter = new SseEmitter(180_000L);
        AtomicBoolean cancelled = new AtomicBoolean();
        Thread worker = Thread.ofVirtual().unstarted(() -> {
            Sessions session = new Sessions();
            session.setSessionId(conversationId);
            SessionMessages message = new SessionMessages();
            message.setUserText(content);
            try {
                emitter.send(SseEmitter.event().name("ready").data(Map.of("requestId", requestId.toString())));
                if (cancelled.get()) {
                    emitter.complete();
                    return;
                }
                var result = dialogueService().message(email, session, message, selectedQuestion, delta -> {
                    try {
                        emitter.send(SseEmitter.event().name("delta").data(Map.of("text", delta)));
                    } catch (IOException failure) {
                        throw new IllegalStateException("스트리밍 연결이 끊겼습니다.", failure);
                    }
                }, cancelled::get);
                if (cancelled.get()) {
                    emitter.complete();
                    return;
                }
                emitter.send(SseEmitter.event().name("done").data(QueryResponse.Detail.from(result)));
                emitter.complete();
            } catch (Exception failure) {
                if (cancelled.get()) {
                    emitter.complete();
                    return;
                }
                try {
                    emitter.send(SseEmitter.event().name("error").data(Map.of("message", "응답을 생성하지 못했습니다. 다시 시도해 주세요.")));
                    emitter.complete();
                } catch (Exception disconnected) {
                    emitter.completeWithError(disconnected);
                }
            } finally {
                activeStreams.remove(requestId);
            }
        });
        ActiveConversationStream active = new ActiveConversationStream(email, cancelled, worker);
        if (activeStreams.putIfAbsent(requestId, active) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 진행 중인 요청입니다.");
        }
        emitter.onTimeout(active::cancel);
        emitter.onError(failure -> active.cancel());
        emitter.onCompletion(active::cancel);
        worker.start();
        return emitter;
    }

    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("/{conversationId}")
    public ResponseEntity<QueryResponse.Detail> detail(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String email = members.email(authorization);
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService().batch(email, conversationId)));
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> rename(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @RequestBody TitleRequest request) {
        String email = members.email(authorization);
        conversationService().rename(email, conversationId, request.getTitle());
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivate(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        conversationService().deactivate(members.email(authorization), conversationId);
        return ResponseEntity.noContent().build();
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
        return ResponseEntity.ok(QueryResponse.Detail.from(
                dialogueService().message(email, session, message, request.getSelectedQuestion(), null, () -> false)));
    }

    /** FR-013: 저장된 답변을 SSE로 전송한다. 생성 중 실시간 조각은 메시지 전송 스트림에서 받는다. */
    @GetMapping(value = "/{conversationId}/messages/{messageId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String answer = conversationService().assistantText(members.email(authorization), conversationId, messageId);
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
        conversationService().assistantText(email, conversationId, messageId);
        audioService().stop(email, conversationId, messageId);
        return ResponseEntity.noContent().build();
    }

    /** FR-026: 자신의 원문 발언 정정. */
    @PatchMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<QueryResponse.Detail> correct(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @Valid @RequestBody MessageRequest request) {
        return ResponseEntity.ok(QueryResponse.Detail.from(
                conversationService().correctMessage(members.email(authorization), conversationId, messageId, request.getContent())));
    }

    // 저장된 본인 발언으로 AI 답변을 재생성하고 갱신된 대화를 반환한다.
    @PostMapping("/{conversationId}/messages/{messageId}/regenerate")
    public ResponseEntity<QueryResponse.Detail> regenerate(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return ResponseEntity.ok(QueryResponse.Detail.from(
                conversationService().regenerateMessage(members.email(authorization), conversationId, messageId)));
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        boolean deleted = conversationService().deactivateMessage(members.email(authorization), conversationId, messageId);
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    /** 첫 메시지 작성 전 인증된 사용자의 음성을 인식한다. 대화는 생성하지 않는다. */
    @PostMapping(value = "/speech-recognitions", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognizeBeforeConversation(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam("file") MultipartFile file) {
        members.email(authorization);
        return ResponseEntity.ok(Map.of("text", audioService().recognize(file)));
    }

    /** FR-010,012,020: 사용자 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech-recognitions", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognize(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @RequestParam("file") MultipartFile file) {
        conversationService().requireConversation(members.email(authorization), conversationId);
        return ResponseEntity.ok(Map.of("text", audioService().recognize(file)));
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. */
    // 선택한 목소리의 인사말을 미리 듣는다.
    @GetMapping(value = "/voices/{voice}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> previewVoice(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("voice") String voice) {
        String email = members.email(authorization);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .cacheControl(CacheControl.noStore()).body(audioService().preview(email, voice));
    }

    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = "audio/wav")
    public ResponseEntity<byte[]> audio(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String email = members.email(authorization);
        String answer = conversationService().assistantText(email, conversationId, messageId);
        byte[] wav = audioService().audio(email, conversationId, messageId, answer);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .header("Cache-Control", "private, no-store").body(wav);
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<List<String>> topics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(conversationService().conversationStarters(members.email(authorization)));
    }
}
