package com.example.everme.service;

import com.example.everme.entity.SessionMessages;
import com.example.everme.exception.ApiException;
import com.example.everme.support.ActiveConversationStream;
import com.example.everme.support.OwnerStreamEvents;
import com.example.everme.support.StreamingAnswerAudio;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 대화 생성·음성 사전 준비·실행 소유권과 취소를 하나의 작업으로 관리한다.
@Service
@Profile("!clone-lab")
public class OwnerStreamService {
  private static final Logger log = LoggerFactory.getLogger(OwnerStreamService.class);
  private final OwnerDialogueService dialogueService;
  private final OwnerAudioService audioService;
  private final ConcurrentHashMap<UUID, ActiveConversationStream> activeStreams = new ConcurrentHashMap<>();

  public OwnerStreamService(OwnerDialogueService dialogueService, OwnerAudioService audioService) {
    this.dialogueService = dialogueService;
    this.audioService = audioService;
  }

  // 요청 식별자를 먼저 등록한 뒤 작업을 시작해 중복 실행과 다른 사용자의 취소를 막는다.
  public ActiveConversationStream start(String email, UUID requestId, SessionMessages message,
      String selectedQuestion, boolean voice, OwnerStreamEvents events) {
    return start(email, requestId, message, null, selectedQuestion, voice, events);
  }

  public ActiveConversationStream startNew(String email, UUID requestId, String content,
      String selectedQuestion, boolean voice, OwnerStreamEvents events) {
    return start(email, requestId, null, content, selectedQuestion, voice, events);
  }

  private ActiveConversationStream start(String email, UUID requestId, SessionMessages message, String content,
      String selectedQuestion, boolean voice, OwnerStreamEvents events) {
    AtomicBoolean cancelled = new AtomicBoolean();
    Thread worker = Thread.ofVirtual().unstarted(() -> run(email, requestId, message, content,
        selectedQuestion, voice, events, cancelled));
    ActiveConversationStream active = new ActiveConversationStream(email, cancelled, worker);
    if (activeStreams.putIfAbsent(requestId, active) != null)
      throw ApiException.conflict("이미 진행 중인 요청입니다.");
    worker.start();
    return active;
  }

  public boolean stop(String email, UUID requestId) {
    ActiveConversationStream active = activeStreams.get(requestId);
    if (active == null || !active.getEmail().equals(email)) return false;
    active.cancel();
    return true;
  }

  private void run(String email, UUID requestId, SessionMessages message, String content,
      String selectedQuestion, boolean voice, OwnerStreamEvents events, AtomicBoolean cancelled) {
    try (com.example.everme.common.Log.Scope trace = com.example.everme.common.Log.open();
        StreamingAnswerAudio prepared = new StreamingAnswerAudio(
        text -> audioService.prepareAudio(email, requestId, text))) {
      events.ready(requestId);
      if (cancelled.get()) { events.complete(); return; }
      java.util.function.Consumer<String> onDelta = delta -> {
        events.delta(delta);
        if (!cancelled.get()) prepared.append(delta);
      };
      Map<String, Object> result = message == null
          ? dialogueService.create(email, content, selectedQuestion, onDelta, cancelled::get)
          : dialogueService.message(email, message, selectedQuestion, onDelta, cancelled::get);
      if (cancelled.get()) { events.complete(); return; }
      List<String> segments = audioService.audioSegments(lastAnswer(result));
      if (voice) deliverAudio(prepared, segments, requestId, events, cancelled);
      else if (!segments.isEmpty()) prepared.retain(segments.getFirst());
      if (cancelled.get()) { events.complete(); return; }
      events.done(result);
      events.complete();
    } catch (Exception failure) {
      if (cancelled.get()) events.complete();
      else events.failed("응답을 생성하지 못했습니다. 다시 시도해 주세요.");
    } finally {
      activeStreams.remove(requestId);
    }
  }

  private String lastAnswer(Map<String, Object> result) {
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> turns = (List<Map<String, Object>>) result.get("turns");
    return (String) turns.getLast().get("assistant_text");
  }

  // 저장된 최종 답변과 일치하는 준비 음성만 반환하며 음성 실패는 텍스트 저장 성공과 분리한다.
  private void deliverAudio(StreamingAnswerAudio prepared, List<String> segments, UUID requestId,
      OwnerStreamEvents events, AtomicBoolean cancelled) throws InterruptedException {
    long waitingAt = System.nanoTime();
    byte[] wav;
    try {
      wav = prepared.finish(segments.getFirst());
    } catch (ExecutionException | IllegalStateException failure) {
      if (!cancelled.get()) events.audioError("답변 음성을 준비하지 못했습니다. 대화 화면에서 다시 재생해 주세요.");
      return;
    }
    if (cancelled.get()) return;
    events.audio(wav, segments.size());
    log.info("owner_audio_prepared req={} preparationMs={} waitAfterSaveMs={}",
        com.example.everme.common.Log.requestNumber(), prepared.elapsedMs(), (System.nanoTime() - waitingAt) / 1_000_000);
  }
}
