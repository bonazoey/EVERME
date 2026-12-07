package com.example.everme.conversation.controller;

import com.example.everme.exception.ApiException;

import java.util.List;
import java.util.Map;

import com.example.everme.conversation.dto.MessageRequest;
import com.example.everme.conversation.dto.TitleRequest;
import com.example.everme.common.FileUploadRequest;
import com.example.everme.conversation.dto.ConversationListRequest;
import com.example.everme.conversation.dto.ConversationStreamRequest;
import com.example.everme.conversation.dto.MessageAudioRequest;
import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.conversation.service.OwnerConversationService;
import com.example.everme.conversation.service.OwnerAudioService;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.support.ActiveConversationStream;
import com.example.everme.conversation.support.OwnerSseEvents;
import jakarta.validation.Valid;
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

// 대화 관리·스트리밍 메시지 전송을 대화 서비스에 연결한다.
@RestController
@RequestMapping(value = "/api/owner", produces = "application/json")
public class OwnerConversationController {
    private final ApiMemberContext members;
    private final OwnerConversationService conversationService;
    private final OwnerAudioService audioService;

    public OwnerConversationController(ApiMemberContext members, OwnerConversationService conversationService,
            OwnerAudioService audioService) {
        this.members = members;
        this.conversationService = conversationService;
        this.audioService = audioService;
    }

    // 인증된 사용자의 실시간 음성 입력 연결을 생성한다.
    @PostMapping(value = "/realtime", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @RequestBody String sdp) {
        String email = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(audioService.connectRealtime(email, sdp));
    }

    // 발급받은 사용자 본인의 실시간 음성 연결을 종료한다.
    @DeleteMapping("/realtime/{id}")
    public ResponseEntity<Void> disconnectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("id") UUID id) {
        String email = members.requireAuthenticatedEmail(authorization);
        audioService.disconnectRealtime(email, id);
        return ResponseEntity.noContent().build();
    }



    /** FR-023: 본인 사용자 대화 조회. */
    @GetMapping("")
    public ResponseEntity<List<QueryResponse.Session>> getConversations(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationListRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        int page = request.getPage(), size = request.getSize();
        if (page < 0 || size < 1 || size > 100) throw ApiException.badRequest("페이지 범위를 확인해 주세요.");
        List<QueryResponse.Session> sessions = conversationService.getConversations(email);
        int from = (int) Math.min((long) page * size, sessions.size());
        int to = (int) Math.min((long) from + size, sessions.size());
        return ResponseEntity.ok(sessions.subList(from, to));
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> createConversationStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        return stream(email, null, request.getContent(), request.getSelectedQuestion(),
                options.getRequestId(), options.getVoice());
    }

    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> sendMessageStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        return stream(email, conversationId, request.getContent(), request.getSelectedQuestion(),
                options.getRequestId(), options.getVoice());
    }

    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> cancelReplyGeneration(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID requestId) {
        String email = members.requireAuthenticatedEmail(authorization);
        if (!conversationService.cancelReplyGeneration(email, requestId)) return ResponseEntity.notFound().build();
        return ResponseEntity.noContent().build();
    }

    // 내부 요청 모델을 구성하고 HTTP 연결 종료를 서비스 작업 취소에 연결한다.
    private ResponseEntity<SseEmitter> stream(String email, Long conversationId, String content, String selectedQuestion, UUID requestId, boolean voice) {
        SseEmitter emitter = new SseEmitter(180_000L);
        ActiveConversationStream active;
        if (conversationId == null) {
            active = conversationService.startNewConversationStream(email, requestId, content, selectedQuestion, voice, new OwnerSseEvents(emitter));
        } else {
            SessionMessages message = new SessionMessages();
            message.setSessionId(conversationId);
            message.setUserText(content);
            active = conversationService.startReplyStream(email, requestId, message, selectedQuestion, voice, new OwnerSseEvents(emitter));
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
    public ResponseEntity<QueryResponse.Detail> getConversation(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String email = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService.getConversation(email, conversationId)));
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> renameConversation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @RequestBody TitleRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        session.setTopic(request.getTitle());
        conversationService.rename(email, session);
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivateConversation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        conversationService.deactivate(members.requireAuthenticatedEmail(authorization), conversationId);
        return ResponseEntity.noContent().build();
    }

    /** FR-013: 저장된 답변을 SSE로 전송한다. 생성 중 실시간 조각은 메시지 전송 스트림에서 받는다. */
    @GetMapping(value = "/{conversationId}/messages/{messageId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamSavedAnswer(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String answer = conversationService.getAssistantText(members.requireAuthenticatedEmail(authorization), conversationId, messageId);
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
    public ResponseEntity<Void> stopMessageAudio(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String email = members.requireAuthenticatedEmail(authorization);
        conversationService.getAssistantText(email, conversationId, messageId);
        audioService.cancelAudioGeneration(email, conversationId, messageId);
        return ResponseEntity.noContent().build();
    }

    /** FR-026: 자신의 원문 발언 정정. */
    @PatchMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<QueryResponse.Detail> correctMessage(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @Valid @RequestBody MessageRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setId(messageId);
        message.setUserText(request.getContent());
        return ResponseEntity.ok(QueryResponse.Detail.from(conversationService.correctMessage(email, message)));
    }

    // 저장된 본인 발언으로 AI 답변을 재생성하고 갱신된 대화를 반환한다.
    @PostMapping("/{conversationId}/messages/{messageId}/regenerate")
    public ResponseEntity<QueryResponse.Detail> regenerateReply(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        return ResponseEntity.ok(QueryResponse.Detail.from(
                conversationService.regenerateMessage(members.requireAuthenticatedEmail(authorization), conversationId, messageId)));
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        boolean deleted = conversationService.deactivateMessage(members.requireAuthenticatedEmail(authorization), conversationId, messageId);
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    /** 첫 메시지 작성 전 인증된 사용자의 음성을 인식한다. 대화는 생성하지 않는다. */
    @PostMapping(value = "/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> recognizeBeforeConversation(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute FileUploadRequest request) {
        members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(Map.of("text", audioService.transcribeAudio(request.getFile())));
    }

    /** FR-010,012,020: 사용자 음성 인식 요청. */
    @PostMapping(value = "/{conversationId}/speech", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> transcribeConversationAudio(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @ModelAttribute FileUploadRequest request) {
        conversationService.requireConversation(members.requireAuthenticatedEmail(authorization), conversationId);
        return ResponseEntity.ok(Map.of("text", audioService.transcribeAudio(request.getFile())));
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. */
    // 선택한 목소리의 인사말을 미리 듣는다.
    @GetMapping(value = "/voices/{voice}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> previewVoice(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("voice") String voice) {
        String email = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .cacheControl(CacheControl.noStore()).body(audioService.getVoicePreview(email, voice));
    }

    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = "audio/wav")
    public ResponseEntity<byte[]> getMessageAudio(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @Valid @ModelAttribute MessageAudioRequest request) {
        String email = members.requireAuthenticatedEmail(authorization);
        Integer segment = request.getSegment();
        String answer = conversationService.getAssistantText(email, conversationId, messageId);
        List<String> segments = segment == null ? List.of(answer) : audioService.splitAnswerIntoAudioSegments(answer);
        if (segment != null && (segment < 0 || segment >= segments.size()))
            throw ApiException.badRequest("음성 구간을 확인해 주세요.");
        byte[] wav = audioService.getOrGenerateAnswerAudio(email, conversationId, messageId,
                segment == null ? answer : segments.get(segment));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .header("X-Audio-Segments", Integer.toString(segment == null ? 1 : segments.size()))
                .header("Cache-Control", "private, no-store").body(wav);
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<?> getSuggestedTopics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(conversationService.getSuggestedQuestions(members.requireAuthenticatedEmail(authorization)));
    }
}
