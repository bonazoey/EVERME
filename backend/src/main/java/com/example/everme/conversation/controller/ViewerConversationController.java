package com.example.everme.conversation.controller;

import com.example.everme.conversation.dto.MessageRequest;
import com.example.everme.conversation.dto.TitleRequest;
import com.example.everme.conversation.dto.ViewerConversationRequest;

import java.io.IOException;
import java.util.Base64;
import java.util.concurrent.ExecutionException;
import java.util.List;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.example.everme.exception.ApiException;
import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.conversation.support.AnswerClaims;
import com.example.everme.conversation.support.SpeechText;
import com.example.everme.conversation.support.StreamingAnswerAudio;
import com.example.everme.conversation.support.ViewerAnswerControl;
import com.example.everme.access.service.AccessHistoryService;
import com.example.everme.conversation.service.SessionService;
import com.example.everme.conversation.service.ViewerConversationService;
import com.example.everme.access.service.ConversationAccessService;
import com.example.everme.conversation.service.VoiceService;
import com.example.everme.common.ApiResponse;
import com.example.everme.conversation.entity.SessionMessages;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import com.example.everme.conversation.entity.Sessions;

// 대변인 대화·기록 관리·요약·음성 요청을 인증과 접근 통제에 연결한다.
@RestController
@RequestMapping(value = "/api/viewer", produces = "application/json")
public class ViewerConversationController {
    private static final Logger log = LoggerFactory.getLogger(ViewerConversationController.class);
    private final ApiMemberContext members;
    private final ViewerConversationService conversations;
    private final SessionService sessions;
    private final ConversationAccessService access;
    // 음성 입력 연결·답변 음성 생성은 소유자 대화의 음성 서비스(이민형 담당)를 그대로 호출한다.
    private final VoiceService voiceService;
    // 진행 중인 스트림 질문(requestId별). 중지 요청은 질문한 이용자 본인만 할 수 있다.
    private final ConcurrentHashMap<UUID, ViewerAnswerControl> activeAnswers = new ConcurrentHashMap<>();
    // 클론 접근 이력(FR-078): 대화 시작·질문·근거 조회·음성 연결·답변 음성의 허용·거부를 남긴다.
    private final AccessHistoryService accessHistory;

    public ViewerConversationController(ApiMemberContext members, ViewerConversationService conversations, SessionService sessions, ConversationAccessService access,
            VoiceService voiceService,
            AccessHistoryService accessHistory) {
        this.members = members;
        this.conversations = conversations;
        this.sessions = sessions;
        this.access = access;
        this.voiceService = voiceService;
        this.accessHistory = accessHistory;
    }

    // 클론 이용 권한을 확인한다. 권한이 없으면 거부 이력을 남기고 403을 그대로 던진다. 허용 이력은 호출한 쪽이 남긴다.
    private int checkAccess(String owner, String viewer, Long sessionId, String action) {
        try {
            return access.requireCloneAccess(owner, viewer);
        } catch (ResponseStatusException denied) {
            if (denied.getStatusCode().value() == HttpStatus.FORBIDDEN.value()) {
                accessHistory.recordDeniedAccess(owner, viewer, sessionId, action, AccessHistoryService.NO_ACTIVE_GRANT, null);
            }
            throw denied;
        }
    }

    // 클론 이용 권한을 확인하고 허용 이력까지 남긴다.
    private int checkAndRecord(String owner, String viewer, Long sessionId, String action) {
        int accessLevel = checkAccess(owner, viewer, sessionId, action);
        accessHistory.recordAllowedAccess(owner, viewer, sessionId, action, accessLevel, null);
        return accessLevel;
    }

    // 지금 등급보다 높은 등급으로 받은 답변이라 거부(403)했으면 등급 초과 거부로 남긴다.
    private void recordLevelDenied(ApiException failure, String owner, String viewer, Long sessionId, String action, int accessLevel) {
        if (failure.status() == HttpStatus.FORBIDDEN.value()) {
            accessHistory.recordDeniedAccess(owner, viewer, sessionId, action, AccessHistoryService.LEVEL_EXCEEDED, accessLevel);
        }
    }

    // 본인 대변인 대화 목록 조회: 지금 이용 권한이 있는 클론과 질문이 있는 대화만 마지막 질문 순으로 반환한다.
    // FR-070
    @GetMapping("")
    public ResponseEntity<ApiResponse> getConversations(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.email(authorization);
        return ResponseEntity.ok(new ApiResponse(sessions.getViewerConversations(viewer)));
    }

    // 소유자 이메일로 대변인 세션을 시작한다. 이용자는 인증 회원으로 고정한다.
    @PostMapping("")
    public ResponseEntity<ApiResponse> createConversation(@RequestHeader(value = "Authorization", required = false) String authorization, @Valid @RequestBody ViewerConversationRequest request) {
        String viewer = members.email(authorization);
        if (request.getCloneId() != null) throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "클론 ID 조회는 아직 지원하지 않습니다. 소유자 이메일을 사용해 주세요.");
        String owner = request.getOwnerEmail();
        int accessLevel = checkAccess(owner, viewer, null, AccessHistoryService.CONVERSATION_START);
        Map<String, Object> started = sessions.createViewerSession(owner, viewer, null);
        Long sessionId = started.get("sessionId") == null ? null : Long.valueOf(String.valueOf(started.get("sessionId")));
        accessHistory.recordAllowedAccess(owner, viewer, sessionId, AccessHistoryService.CONVERSATION_START, accessLevel, null);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ApiResponse(started));
    }

    // 본인 대변인 대화 한 건 조회: 이전 대화도 열 수 있다. 지금 권한을 다시 확인하고, 지금 등급보다 높은 등급으로 받은 답변은 가린다.
    // FR-070
    @GetMapping("/{conversationId}")
    public ResponseEntity<ApiResponse> getConversation(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId) {
        String viewer = members.email(authorization);
        String owner = access.requireAccessibleConversationOwner(viewer, conversationId);
        int accessLevel = access.requireCloneAccess(owner, viewer);
        Map<String, Object> history = sessions.getViewerConversationHistory(owner, viewer, conversationId, accessLevel);
        if (!conversationId.toString().equals(String.valueOf(history.get("sessionId")))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "대화를 찾을 수 없습니다.");
        }
        // 화면이 대화 상대 클론을 표시할 수 있도록 서버가 확인한 소유자 이메일을 함께 반환한다.
        Map<String, Object> result = new LinkedHashMap<>(history);
        result.put("ownerEmail", owner);
        return ResponseEntity.ok(new ApiResponse(result));
    }

    /** FR-022; 화면: 대화 제목 변경. */
    @PatchMapping("/{conversationId}")
    public ResponseEntity<Void> renameConversation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @Valid @RequestBody TitleRequest request) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        Sessions session = new Sessions();
        session.setSessionId(conversationId);
        session.setTopic(request.getTitle());
        sessions.renameViewerSession(owner, viewer, session);
        return ResponseEntity.noContent().build();
    }

    /** FR-027; NFR-013: 세션 논리 비활성화. */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> deactivateConversation(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        String viewer = members.email(authorization);
        sessions.deactivateViewerSession(access.requireParticipantConversationOwner(viewer, conversationId), viewer, conversationId);
        return ResponseEntity.noContent().build();
    }

    /** FR-058,060~068,070: 대변인 질문 저장·RAG·응답 생성. 권한 검색·노출 검사·근거 저장은 후속 서비스 내부 작업. */
    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<ApiResponse> sendMessage(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @Valid @RequestBody MessageRequest request) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        // 질문 시점의 활성 권한 등급으로 검색 범위와 답변 규칙을 정한다.
        int accessLevel = checkAndRecord(owner, viewer, conversationId, AccessHistoryService.MESSAGE_SEND);
        SessionMessages message = new SessionMessages();
        message.setSessionId(conversationId);
        message.setUserText(request.getContent());
        Map<String, Object> result = conversations.generateAndSaveAnswer(owner, viewer, message, accessLevel);
        // 신뢰성 판정(reliability.status=PENDING)은 응답을 붙잡지 않도록 뒤에서 마쳐 저장한다. 결과는 대화 이력·근거 조회로 본다.
        Thread.ofVirtual().name("viewer-reliability").start(
                () -> completeReliabilityQuietly(owner, viewer, conversationId, request.getContent(), result));
        return ResponseEntity.ok(new ApiResponse(result));
    }

    // 저장된 답변의 신뢰성 판정을 마친다. 답변은 이미 저장·응답했으므로 실패해도 오류를 내지 않는다.
    private Map<String, Object> completeReliabilityQuietly(String owner, String viewer, Long conversationId, String question, Map<String, Object> answer) {
        try {
            return conversations.completeReliability(owner, viewer, conversationId, question, answer);
        } catch (RuntimeException failure) {
            log.warn("viewer_reliability_failed conversationId={} status={}", conversationId, failure.getMessage());
            return null;
        }
    }

    // 대변인 질문을 스트림으로 보낸다. FR-013, FR-018
    // 이벤트: ready(requestId) → status(stage: searching·thinking·viewer_history·memory·profile·checking) → done(저장된 답변) 또는 error.
    // done의 reliability.status가 PENDING이면 이어서 reliability(messageId·판정 결과) 이벤트를 보내고 닫는다.
    // 검증 전 문장은 보내지 않는다(사실·추론 검증과 근거 확인이 끝난 답변만 done으로 보낸다).
    // voice=true(음성 대화)면 근거 확인으로 답변이 확정되는 즉시 첫 구간 음성을 만들어 저장을 기다리지 않고
    // audio_chunk(PCM)·audio_end·audio_error로 보내고, 저장 후 done 앞에 audio_segments(전체 구간 수)를 보낸다.
    // 저장 전 재확인·저장이 실패하면 error를 보내며 화면은 재생 중인 첫 구간을 멈춘다.
    // 권한·대화 확인은 스트림을 열기 전에 해서 일반 오류 응답(403·404)으로 돌려준다.
    @PostMapping(value = "/{conversationId}/messages/stream", produces = { MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_JSON_VALUE })
    public ResponseEntity<SseEmitter> sendMessageStream(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @RequestParam("requestId") UUID requestId,
            @RequestParam(value = "voice", defaultValue = "false") boolean voice,
            @Valid @RequestBody MessageRequest request) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        int accessLevel = checkAndRecord(owner, viewer, conversationId, AccessHistoryService.MESSAGE_SEND);
        ViewerConversationService service = conversations;
        SseEmitter emitter = new SseEmitter(180_000L);
        // 화면이 다른 대화로 옮겨 연결을 끊어도 답변은 끝까지 만들어 저장한다. 중지 요청(stopStream)만 생성을 멈춘다.
        ViewerAnswerControl control = new ViewerAnswerControl(viewer, conversationId, requestId, request.getContent(),
                // 진행 알림: 현재 단계와 지금까지의 단계 목록(시작 시각·찾은 건수). 화면은 이 목록을 그대로 그린다.
                progress -> sendQuietly(emitter, "status", progress));
        // 검증 전 초안(지금까지의 답변 문장 전체). 화면은 "확인 전"으로 보여 주고 done이 오면 바꿔 끼운다.
        control.onDraft(text -> sendQuietly(emitter, "draft", Map.of("text", text)));
        if (activeAnswers.putIfAbsent(requestId, control) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 진행 중인 요청입니다.");
        }
        // 첫 구간 음성은 클론 소유자가 고른 목소리로 만든다. 음성을 만들기 시작할 때 /audio 요청과 같은 접근 기록을 남긴다.
        StreamingAnswerAudio audio = voice ? new StreamingAnswerAudio((text, onPcm) -> {
            accessHistory.recordAllowedAccess(owner, viewer, conversationId, AccessHistoryService.MESSAGE_AUDIO, accessLevel, null);
            voiceService.prepareFirstSegmentSpeech(owner, text, onPcm);
        }, audioEvents(emitter, requestId)) : null;
        // 답변이 확정되면 진행 목록에 "목소리 준비" 단계를 보이고 첫 구간 음성을 만들기 시작한다.
        if (audio != null) control.onConfirmed(answer -> {
            control.status("voicing");
            audio.complete(AnswerClaims.speech(answer));
        });
        Thread worker = Thread.ofVirtual().unstarted(() -> {
            try {
                sendQuietly(emitter, "ready", Map.of("requestId", requestId.toString()));
                SessionMessages message = new SessionMessages();
                message.setSessionId(conversationId);
                message.setUserText(request.getContent());
                Map<String, Object> result = service.generateAndSaveAnswer(owner, viewer, message, accessLevel, control);
                List<String> segments = audio == null ? List.of() : SpeechText.split(AnswerClaims.speech(result));
                // 읽을 글 전체(speech)도 보내 화면이 구간 끝 위치를 답변 글 위치로 바꿔 소리에 맞춰 드러내게 한다.
                if (!segments.isEmpty()) sendQuietly(emitter, "audio_segments",
                        Map.of("segmentCount", segments.size(), "speech", String.join("", segments)));
                sendQuietly(emitter, "done", result);
                // 첫 구간 음성을 다 보낸 뒤에 연결을 닫도록 기다린다. 음성 실패는 audio_error로 이미 알렸다.
                if (!segments.isEmpty()) awaitFirstSegment(audio, segments.getFirst(), requestId, control);
                // 답변은 저장됐다. 돌아온 화면이 "생성 중"으로 보지 않게 진행 목록에서 먼저 뺀 뒤,
                // 신뢰성 판정을 마쳐 같은 연결로 reliability 이벤트를 보낸다(화면은 근거 패널의 판정만 나중에 채운다).
                activeAnswers.remove(requestId, control);
                Map<String, Object> judged = completeReliabilityQuietly(owner, viewer, conversationId, request.getContent(), result);
                if (judged != null) sendQuietly(emitter, "reliability", judged);
                completeQuietly(emitter);
            } catch (Exception failure) {
                // 중지된 요청은 오류 없이 끝낸다(저장 전이면 아무것도 저장되지 않았다).
                if (control.isCancelled()) {
                    completeQuietly(emitter);
                    return;
                }
                int status = failure instanceof ApiException api ? api.status()
                        : failure instanceof ResponseStatusException statusFailure ? statusFailure.getStatusCode().value() : 500;
                String reason = failure instanceof ApiException api ? api.getMessage()
                        : failure instanceof ResponseStatusException statusFailure && statusFailure.getReason() != null ? statusFailure.getReason()
                        : "답변을 만들지 못했어요. 다시 시도해 주세요.";
                sendQuietly(emitter, "error", Map.of("status", status, "message", reason));
                completeQuietly(emitter);
            } finally {
                activeAnswers.remove(requestId, control);
                if (audio != null) audio.close();
            }
        });
        control.attach(worker);
        worker.start();
        // Next.js 프록시가 응답을 gzip으로 압축하며 모아 두면 진행 단계·초안이 끝에 한꺼번에 도착한다.
        // 소유자 대화 스트림과 같이 압축·버퍼링을 끈다.
        return ResponseEntity.ok()
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache, no-transform")
                .body(emitter);
    }

    // 첫 구간 음성 조각을 만들어지는 대로 보낸다(음성 준비 스레드에서 호출된다).
    private static StreamingAnswerAudio.Listener audioEvents(SseEmitter emitter, UUID requestId) {
        long startedAt = System.nanoTime();
        return new StreamingAnswerAudio.Listener() {
            private boolean first = true;

            @Override
            public void chunk(String text, byte[] pcm) {
                // segmentEnd·text는 첫 구간의 읽을 글 끝 위치와 그 글이다(화면이 글을 소리에 맞춰 드러낼 때 쓴다).
                sendQuietly(emitter, "audio_chunk", Map.of("pcm", Base64.getEncoder().encodeToString(pcm),
                        "segmentEnd", text.length(), "text", text));
                if (first) {
                    first = false;
                    log.info("viewer_speech_first_chunk requestId={} chars={} sinceRequestMs={}",
                            requestId, text.length(), (System.nanoTime() - startedAt) / 1_000_000);
                }
            }

            @Override
            public void end(String text) {
                sendQuietly(emitter, "audio_end", Map.of());
            }

            @Override
            public void failed(String text, RuntimeException failure) {
                sendQuietly(emitter, "audio_error", Map.of("message", "답변 음성을 준비하지 못했어요. 답변 옆 버튼으로 다시 들어 주세요."));
            }
        };
    }

    // 첫 구간 음성을 다 보낼 때까지 기다린다. 확정 답변으로 먼저 만든 첫 구간이 저장된 답변의 첫 구간과 다르면 기록만 남긴다
    // (이후 구간은 저장된 답변으로 이어서 재생된다).
    private static void awaitFirstSegment(StreamingAnswerAudio audio, String savedFirstSegment, UUID requestId,
            ViewerAnswerControl control) throws InterruptedException {
        try {
            if (!audio.await(savedFirstSegment, control::isCancelled)) return;
        } catch (ExecutionException failure) {
            return;
        }
        if (!savedFirstSegment.equals(audio.preparedText()))
            log.warn("viewer_speech_early_mismatch requestId={}", requestId);
        log.info("viewer_speech_prepared requestId={} preparationMs={}", requestId, audio.elapsedMs());
    }

    // 스트림으로 이벤트를 보낸다. 화면이 이미 연결을 끊었으면 보내지 않고 넘어간다(답변 생성은 계속한다).
    // 음성 조각은 음성 준비 스레드가 답변 스레드와 동시에 보내므로 한 연결의 전송을 직렬화한다.
    private static void sendQuietly(SseEmitter emitter, String name, Object data) {
        synchronized (emitter) {
            try {
                emitter.send(SseEmitter.event().name(name).data(data));
            } catch (IOException | IllegalStateException disconnected) {
                // 연결이 끊긴 화면은 돌아와서 진행 중 조회(pending)와 대화 이력으로 결과를 본다.
            }
        }
    }

    private static void completeQuietly(SseEmitter emitter) {
        synchronized (emitter) {
            try {
                emitter.complete();
            } catch (IllegalStateException alreadyClosed) {
                // 이미 닫힌 연결이다.
            }
        }
    }

    // 이 대화에서 아직 만들고 있는 내 답변을 조회한다. 다른 대화를 보다 돌아온 화면이 "답변 생성 중"을 다시 보여 줄 때 쓴다.
    // 진행 중이면 pending=true와 요청 ID·질문·현재 단계·단계 목록·시작 시각·지난 시간을, 없으면 pending=false만 돌려준다. FR-013, FR-018
    @GetMapping("/{conversationId}/pending")
    public ResponseEntity<ApiResponse> getPendingReply(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        String viewer = members.email(authorization);
        access.requireParticipantConversationOwner(viewer, conversationId);
        Map<String, Object> result = new LinkedHashMap<>();
        activeAnswers.values().stream()
                .filter(control -> conversationId.equals(control.getSessionId()) && viewer.equals(control.getViewerEmail()) && !control.isCancelled())
                .min(Comparator.comparing(ViewerAnswerControl::getStartedAt))
                .ifPresentOrElse(control -> {
                    result.put("pending", true);
                    result.put("requestId", control.getRequestId().toString());
                    result.put("question", control.getQuestion());
                    Map<String, Object> progress = control.progress();
                    result.put("stage", progress.get("stage"));
                    result.put("steps", progress.get("steps"));
                    result.put("elapsedMs", progress.get("elapsedMs"));
                    result.put("draft", control.getDraft());
                    result.put("startedAt", control.getStartedAt().toString());
                }, () -> result.put("pending", false));
        return ResponseEntity.ok(new ApiResponse(result));
    }

    // 진행 중인 대변인 답변 스트림을 중지한다. 저장을 시작한 뒤라면 답변은 그대로 저장된다. FR-018
    @PostMapping("/stream/{requestId}/stop")
    public ResponseEntity<Void> cancelReplyGeneration(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("requestId") UUID requestId) {
        String viewer = members.email(authorization);
        ViewerAnswerControl control = activeAnswers.get(requestId);
        if (control == null || !control.getViewerEmail().equals(viewer)) return ResponseEntity.notFound().build();
        control.cancel();
        return ResponseEntity.noContent().build();
    }

    // 현재 공개 등급으로 확인한 저장 답변을 소유자와 동일한 SSE 형식으로 전송한다.
    @GetMapping(value = "/{conversationId}/messages/{messageId}/events", produces = {MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<SseEmitter> streamSavedAnswer(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        int level = checkAccess(owner, viewer, conversationId, AccessHistoryService.MESSAGE_READ);
        String answer;
        try {
            answer = conversations.getAssistantText(owner, viewer, conversationId, messageId, level);
        } catch (ApiException failure) {
            recordLevelDenied(failure, owner, viewer, conversationId, AccessHistoryService.MESSAGE_READ, level);
            throw failure;
        }
        accessHistory.recordAllowedAccess(owner, viewer, conversationId, AccessHistoryService.MESSAGE_READ, level, null);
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
        return ResponseEntity.ok().header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no").body(emitter);
    }

    /** FR-027; NFR-013: 메시지 논리 비활성화. */
    @DeleteMapping("/{conversationId}/messages/{messageId}")
    public ResponseEntity<Map<String, Boolean>> deleteMessage(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String viewer = members.email(authorization);
        boolean deleted = sessions.deactivateViewerMessage(access.requireParticipantConversationOwner(viewer, conversationId), viewer, conversationId, messageId);
        return ResponseEntity.ok(Map.of("conversationDeleted", deleted));
    }

    // 본인 대화의 기존 요약과 최근 문맥을 반환한다. 권한 하향으로 기존 요약을 제거하지 않는다.
    @GetMapping("/{conversationId}/context")
    public ResponseEntity<ApiResponse> getConversationContext(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        Map<String, Object> result = sessions.prepareViewerConversationContext(owner, viewer, conversationId);
        accessHistory.recordAllowedAccess(owner, viewer, conversationId, AccessHistoryService.SUMMARY_READ, null, null);
        return ResponseEntity.ok(new ApiResponse(result));
    }

    // FR-064·069: 답변 근거의 원본 기록을 조회한다. 현재 활성 권한 등급으로 다시 확인해 등급 밖 출처는 가린다.
    @GetMapping("/{conversationId}/messages/{messageId}/evidence")
    public ResponseEntity<?> getAnswerEvidence(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        int accessLevel = checkAccess(owner, viewer, conversationId, AccessHistoryService.EVIDENCE_READ);
        Map<String, Object> evidence;
        try {
            evidence = conversations.evidence(owner, viewer, conversationId, messageId, accessLevel);
        } catch (ApiException failure) {
            recordLevelDenied(failure, owner, viewer, conversationId, AccessHistoryService.EVIDENCE_READ, accessLevel);
            throw failure;
        }
        // 등급 밖이라 가린 출처가 있으면 '일부 가림'으로 남긴다.
        accessHistory.recordEvidenceRead(owner, viewer, conversationId, accessLevel, evidence);
        return ResponseEntity.ok(new ApiResponse(evidence));
    }

    // 대변인 답변 음성: 지금 권한·등급을 다시 확인하고, 서버 규칙으로 만든 문장(추론 앞 "제 추측으로는"·"내 생각엔", 불확실 안내)을 읽는다. FR-059
    // 생성은 소유자 대화와 같은 VoiceService(TTS 모델)를 쓰며, 만드는 대로 PCM(24kHz·16bit·모노) 조각을 흘려 보낸다.
    // 오류 응답은 JSON으로 받을 수 있게 produces에 application/json도 둔다.
    @GetMapping(value = "/{conversationId}/messages/{messageId}/audio", produces = { "audio/pcm", MediaType.APPLICATION_JSON_VALUE })
    public ResponseEntity<StreamingResponseBody> getMessageAudio(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("conversationId") Long conversationId, @PathVariable("messageId") Long messageId,
            @RequestParam(value = "segment", required = false) Integer segment) {
        String viewer = members.email(authorization);
        String owner = access.requireParticipantConversationOwner(viewer, conversationId);
        int accessLevel = checkAccess(owner, viewer, conversationId, AccessHistoryService.MESSAGE_AUDIO);
        String speech;
        try {
            speech = conversations.getAnswerSpeechText(owner, viewer, conversationId, messageId, accessLevel);
        } catch (ApiException failure) {
            recordLevelDenied(failure, owner, viewer, conversationId, AccessHistoryService.MESSAGE_AUDIO, accessLevel);
            throw failure;
        }
        // 음성 대화 화면은 긴 답변을 구간(segment)으로 나눠 차례로 받는다(소유자 대화 음성과 같은 규칙). 구간을 안 주면 전체를 한 번에 읽는다.
        List<String> segments = segment == null ? List.of(speech) : SpeechText.split(speech);
        if (segment != null && (segment < 0 || segment >= segments.size()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "음성 구간을 확인해 주세요.");
        if (segment == null || segment == 0)
            accessHistory.recordAllowedAccess(owner, viewer, conversationId, AccessHistoryService.MESSAGE_AUDIO, accessLevel, null);
        // VoiceService는 첫 인자 회원의 설정으로 목소리를 고른다. 클론은 소유자가 고른 목소리로 말하므로 소유자 이메일을 넘긴다.
        String text = segments.get(segment == null ? 0 : segment);
        // 이 구간이 끝나는 읽을 글(speech) 위치. 화면은 이 위치로 답변 글을 소리에 맞춰 드러낸다.
        int segmentEnd = 0;
        for (int index = 0; index <= (segment == null ? segments.size() - 1 : segment); index++)
            segmentEnd += segments.get(index).length();
        StreamingResponseBody body = output -> voiceService.streamAnswerSpeech(owner, text, output);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/pcm"))
                .header("X-Audio-Segments", Integer.toString(segments.size()))
                .header("X-Audio-Segment-End", Integer.toString(segmentEnd))
                .header("Cache-Control", "private, no-store").header("X-Accel-Buffering", "no").body(body);
    }

    // 대변인 대화의 실시간 음성 입력 연결을 만든다. 듣기·발화 구분·전사만 하며 모델이 스스로 답하지 않는다(VoiceService 설정).
    // 대화할 클론의 이용 권한이 있어야 연결한다.
    @PostMapping(value = "/voice-input", consumes = "application/sdp")
    public ResponseEntity<Map<String, String>> connectVoiceInput(@RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestParam("ownerEmail") String ownerEmail, @RequestBody String sdp) {
        String viewer = members.email(authorization);
        checkAndRecord(ownerEmail, viewer, null, AccessHistoryService.VOICE_CONNECT);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(voiceService.connectVoiceInput(viewer, sdp));
    }

    // 이용자 본인의 실시간 음성 연결을 종료한다. 이미 끝난 연결도 성공으로 처리한다.
    @DeleteMapping("/voice-input/{id}")
    public ResponseEntity<Void> disconnectVoiceInput(@RequestHeader(value = "Authorization", required = false) String authorization,
            @PathVariable("id") UUID id) {
        String viewer = members.email(authorization);
        voiceService.disconnectVoiceInput(viewer, id);
        return ResponseEntity.noContent().build();
    }

    // 선택한 클론과 로그인 이용자 사이의 최신 대화 이력을 조회한다.
    @GetMapping("/current")
    public ApiResponse getCurrentConversation(@RequestHeader(value = "Authorization", required = false) String authorization, @RequestParam("ownerEmail") String ownerEmail) {
        String viewer = members.email(authorization);
        int accessLevel = access.requireCloneAccess(ownerEmail, viewer);
        return new ApiResponse(sessions.getCurrentViewerConversationHistory(ownerEmail, viewer, accessLevel));
    }
}
