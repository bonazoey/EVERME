package com.example.everme.conversation.controller;

import com.example.everme.exception.ApiException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.conversation.dto.MessageRequest;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.conversation.dto.TitleRequest;
import com.example.everme.conversation.dto.ConversationListRequest;
import com.example.everme.conversation.dto.ConversationStreamRequest;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.conversation.service.OwnerAudioService;
import com.example.everme.conversation.service.OwnerConversationService;
import com.example.everme.conversation.service.OwnerSessionService;
import com.example.everme.conversation.support.ActiveConversationStream;
import com.example.everme.conversation.support.OwnerSseEvents;

// 대화 관리·스트리밍 메시지 전송을 대화 서비스에 연결한다.
@RestController
@RequestMapping(value = "/api/owner", produces = "application/json")
public class OwnerConversationController {
    // 필드
    // Authorization 헤더에서 인증된 회원 이메일을 꺼낸다.
    private final ApiMemberContext apiMemberContext;
    private final OwnerConversationService conversationService;
    private final OwnerSessionService sessionService;
    private final OwnerAudioService audioService;

    // 생성자
    public OwnerConversationController(ApiMemberContext apiMemberContext, OwnerConversationService conversationService,
            OwnerSessionService sessionService, OwnerAudioService audioService) {
        this.apiMemberContext = apiMemberContext;
        this.conversationService = conversationService;
        this.sessionService = sessionService;
        this.audioService = audioService;
    }

    // 인증된 사용자의 실시간 음성 입력 연결을 생성한다.
    @PostMapping(value = "/realtime", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization, @RequestBody String sdp) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(audioService.connectRealtime(email, sdp));
    }

    // 발급받은 사용자 본인의 실시간 음성 연결을 종료한다.
    @DeleteMapping("/realtime/{id}")
    public ResponseEntity<Void> disconnectRealtime(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("id") UUID id) {
        String email = apiMemberContext.email(authorization);
        audioService.disconnectRealtime(email, id);
        return ResponseEntity.noContent().build();
    }

    /** FR-023: 본인 사용자 대화 조회. page·size 범위는 ConversationListRequest(@Min, @Max)에서 검증한다. */
    @GetMapping("")
    public ResponseEntity<List<QueryResponse.Session>> list(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationListRequest request) {
        String email = apiMemberContext.email(authorization);
        int page = request.getPage();
        int size = request.getSize();
        List<QueryResponse.Session> sessions = sessionService.getConversations(email);
        int from = (int) Math.min((long) page * size, sessions.size());
        int to = (int) Math.min((long) from + size, sessions.size());
        return ResponseEntity.ok(sessions.subList(from, to));
    }

    // 새 대화를 시작하며 첫 발언의 AI 답변을 SSE로 스트리밍한다.
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> createStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.email(authorization);
        return stream(email, null, options, request);
    }

    // 기존 대화방에 발언을 보내고 AI 답변을 SSE로 스트리밍한다.
    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> sendStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.email(authorization);
        return stream(email, conversationId, options, request);
    }

    // 본인이 시작한 스트리밍 답변 생성을 중단한다. 진행 중인 요청이 없으면 404다.
    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> stopStream(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable UUID requestId) {
        String email = apiMemberContext.email(authorization);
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
        String email = apiMemberContext.email(authorization);
        QueryResponse.Detail detail = QueryResponse.Detail.from(sessionService.getConversation(email, conversationId));
        return ResponseEntity.ok(detail);
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> rename(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @Valid @RequestBody TitleRequest request) {
        String email = apiMemberContext.email(authorization);
        Sessions session = sessionEntity(conversationId);
        session.setTopic(request.getTitle());
        sessionService.rename(email, session);
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivate(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        sessionService.deactivate(apiMemberContext.email(authorization), conversationId);
        return ResponseEntity.noContent().build();
    }

    /** FR-018: 응답 생성·음성 출력 중단. */
    @PostMapping("/{conversationId}/messages/{messageId}/stop")
    public ResponseEntity<Void> stop(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @PathVariable Long messageId) {
        String email = apiMemberContext.email(authorization);
        conversationService.getAssistantText(email, conversationId, messageId);
        audioService.cancelAudioGeneration(email, conversationId, messageId);
        return ResponseEntity.noContent().build();
    }

    /** FR-026: 자신의 원문 발언을 정정하고 새 AI 답변을 SSE로 스트리밍한다. 음성 옵션은 사용하지 않는다. */
    @PatchMapping(value = "/{conversationId}/messages/{messageId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> correct(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @PathVariable Long messageId,
            @Valid @ModelAttribute ConversationStreamRequest options,
            @Valid @RequestBody MessageRequest request) {
        String email = apiMemberContext.email(authorization);
        SessionMessages message = messageEntity(conversationId, messageId);
        message.setUserText(request.getContent());
        SseEmitter emitter = new SseEmitter(180_000L);
        return sse(emitter, conversationService.startRewriteStream(email, options.getRequestId(), message, false,
                new OwnerSseEvents(emitter)));
    }

    // 저장된 본인 발언으로 AI 답변을 재생성해 SSE로 스트리밍한다. 음성 옵션은 사용하지 않는다.
    @PostMapping(value = "/{conversationId}/messages/{messageId}/regenerate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> regenerateReply(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @PathVariable Long messageId,
            @Valid @ModelAttribute ConversationStreamRequest options) {
        String email = apiMemberContext.email(authorization);
        SseEmitter emitter = new SseEmitter(180_000L);
        return sse(emitter, conversationService.startRewriteStream(email, options.getRequestId(),
                messageEntity(conversationId, messageId), true, new OwnerSseEvents(emitter)));
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @PathVariable Long messageId) {
        boolean deleted = conversationService.deactivateMessage(apiMemberContext.email(authorization),
                messageEntity(conversationId, messageId));
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    // 선택한 목소리의 인사말을 미리 듣는다.
    @GetMapping(value = "/voices/{voice}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> previewVoice(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("voice") String voice) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .cacheControl(CacheControl.noStore()).body(audioService.getVoicePreview(email, voice));
    }

    /** FR-011: 사용자 대화 AI 응답 음성 조회. 구간 수는 X-Audio-Segments, 이 구간이 끝나는 답변 글자 위치는 X-Audio-Segment-End 헤더로 알린다. */
    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = "audio/wav")
    public ResponseEntity<byte[]> audio(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable Long conversationId,
            @PathVariable Long messageId,
            @RequestParam(value = "segment", required = false) @Min(0) Integer segment) {
        String email = apiMemberContext.email(authorization);
        String answer = conversationService.getAssistantText(email, conversationId, messageId);
        // segment가 없으면 답변 전체를 한 구간으로 읽는다. 음수는 @Min(0) 파라미터 검증에서 거절한다.
        int segmentCount = 1;
        int segmentEnd = answer.length();
        String speech = answer;
        if (segment != null) {
            List<String> segments = audioService.splitAnswerIntoAudioSegments(answer);
            if (segment >= segments.size()) {
                throw ApiException.badRequest("음성 구간을 확인해 주세요.");
            }
            segmentCount = segments.size();
            speech = segments.get(segment);
            // 화면이 음성 재생에 맞춰 답변을 보여 줄 수 있게 이 구간까지의 누적 길이를 알린다.
            segmentEnd = 0;
            for (int index = 0; index <= segment; index++) {
                segmentEnd += segments.get(index).length();
            }
        }
        byte[] wav = audioService.getOrGenerateAnswerAudio(email, conversationId, messageId, speech);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav"))
                .header("X-Audio-Segments", Integer.toString(segmentCount))
                .header("X-Audio-Segment-End", Integer.toString(segmentEnd))
                .header("Cache-Control", "private, no-store").body(wav);
    }

    /** FR-017: 대화 주제 추천. */
    @GetMapping("/topics")
    public ResponseEntity<?> getSuggestedTopics(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(conversationService.getSuggestedQuestions(apiMemberContext.email(authorization)));
    }

    // 경로의 대화방·메시지 ID로 서비스에 전달할 메시지 식별자를 구성한다.
    private SessionMessages messageEntity(Long conversationId, Long messageId) {
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setId(messageId);
        return message;
    }

    // 제목 변경에 전달할 대화방 엔티티의 식별자를 구성한다.
    private Sessions sessionEntity(Long conversationId) {
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        return session;
    }

    // 요청 DTO를 엔티티로 변환해 답변 스트리밍을 시작한다. 새 대화면 conversationId가 null이다.
    private ResponseEntity<SseEmitter> stream(String email, Long conversationId, ConversationStreamRequest options,
            MessageRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setUserText(request.getContent());
        return sse(emitter, conversationService.startReplyStream(email, options.getRequestId(), message,
                request.getSelectedQuestion(), options.getVoice(), new OwnerSseEvents(emitter)));
    }

    // SSE 응답을 구성한다. 연결 종료(다른 대화방 이동·탭 닫기·시간 초과)는 작업을 취소하지 않아 답변은 끝까지 생성·저장된다.
    // 취소는 사용자가 중지 버튼으로 보내는 stop 요청(cancelReplyGeneration)으로만 한다.
    private ResponseEntity<SseEmitter> sse(SseEmitter emitter, ActiveConversationStream active) {
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache, no-transform")
                .body(emitter);
    }
}
