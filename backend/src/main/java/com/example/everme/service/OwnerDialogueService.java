package com.example.everme.service;

import java.util.ArrayList;

import com.example.everme.dto.QueryResponse;
import com.example.everme.support.AnalysisSegment;
import jakarta.annotation.PreDestroy;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import com.example.everme.entity.SessionMessages;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// 일반 사용자 메시지 저장 후 20쌍 분석·프로필 반영·대시보드 평가를 순서대로 실행한다.
@Service
public class OwnerDialogueService {
  private static final Logger log = LoggerFactory.getLogger(OwnerDialogueService.class);
  private final OwnerConversationService conversations;
  private final AnalysisService analysis;
  private final AssessmentService assessments;
  // 여러 회원의 수동 분석을 합쳐 최대 네 요청만 동시에 실행한다.
  private final ExecutorService analysisExecutor = Executors.newFixedThreadPool(4, Thread.ofVirtual().factory());

  @PreDestroy
  public void shutdown() {
    analysisExecutor.shutdownNow();
  }

  private static final class SegmentResult {
    private final int index;
    private final Map<String, Object> data;
    private final RuntimeException failure;

    private SegmentResult(int index, Map<String, Object> data, RuntimeException failure) {
      this.index = index;
      this.data = data;
      this.failure = failure;
    }
  }

  public OwnerDialogueService(OwnerConversationService conversations, AnalysisService analysis, AssessmentService assessments) {
    this.conversations = conversations;
    this.analysis = analysis;
    this.assessments = assessments;
  }

  // 저장된 메시지는 후속 분석 실패와 무관하게 반환하고 미완료 처리는 다음 메시지에서 재시도한다.
  public Map<String, Object> message(String email, SessionMessages message) {
    return message(email, message, null, null, () -> false);
  }

  public Map<String, Object> message(String email, SessionMessages message,
      Consumer<String> onDelta) {
    return message(email, message, null, onDelta, () -> false);
  }

  public Map<String, Object> message(String email, SessionMessages message,
      Consumer<String> onDelta, BooleanSupplier cancelled) {
    return message(email, message, null, onDelta, cancelled);
  }

  public Map<String, Object> message(String email, SessionMessages message,
      String selectedQuestion, Consumer<String> onDelta, BooleanSupplier cancelled) {
    return respond(email, message.getSessionId(), message.getUserText(), selectedQuestion, onDelta, cancelled);
  }

  // 새 대화에는 본문 하나만 필요하므로 엔티티로 감싸지 않는다.
  public Map<String, Object> create(String email, String content, String selectedQuestion,
      Consumer<String> onDelta, BooleanSupplier cancelled) {
    return respond(email, null, content, selectedQuestion, onDelta, cancelled);
  }

  private Map<String, Object> respond(String email, Long sessionId, String content,
      String selectedQuestion, Consumer<String> onDelta, BooleanSupplier cancelled) {
    List<String> questions = assessments.suggestedQuestions(email);
    if (questions == null) questions = List.of();
    String question = selectedQuestion == null ? null : selectedQuestion.strip();
    if (question != null && (question.isEmpty() || question.length() > 500)) question = null;
    if (question != null && !questions.contains(question)) {
      questions = new ArrayList<>(questions);
      questions.add(question);
    }
    Map<String, Object> response = conversations.message(email, sessionId, null,
        content, questions, question, onDelta, cancelled);
    Long id = ((Number) response.get("id")).longValue();
    Runnable followUp = () -> {
      try {
        if (onDelta != null) conversations.synchronizeContext(id);
        analysis.analyzeCompletedContexts(email, id);
        assessments.assessIfChanged(email);
      } catch (RuntimeException failure) {
        log.error("owner_analysis_deferred ownerEmail={} sessionId={}", email, id, failure);
      }
    };
    // 답변 완료를 요약·분석·평가의 완료까지 지연시키지 않는다.
    if (onDelta == null) followUp.run();
    else Thread.ofVirtual().name("owner-follow-up-" + id).start(followUp);
    return response;
  }

  // 미분석 구간을 병렬 분석한 뒤 누적 프로필을 한 번 평가한다.
  public Map<String, Object> refreshPending(String email) {
    return refreshPending(email, progress -> {});
  }

  // 분석 구간 수와 최종 평가 한 회를 기준으로 진행률을 전달한다.
  public Map<String, Object> refreshPending(String email, Consumer<Map<String, Object>> onProgress) {
    List<Long> sessionIds = new ArrayList<>();
    for (QueryResponse.Session session : conversations.batches(email)) {
      if (session.getTurnCount() != null && session.getTurnCount() > 0
          && !"saved".equals(session.getStatus())) sessionIds.add(session.getId());
    }
    List<AnalysisSegment> segments = analysis.preparePendingSegments(email, sessionIds);
    int total = segments.size() + 1;
    int completed = 0;
    Set<Long> analyzed = new HashSet<>();
    Set<Long> failed = new HashSet<>();
    CompletionService<SegmentResult> completion = new ExecutorCompletionService<>(analysisExecutor);
    List<Future<SegmentResult>> futures = new ArrayList<>();
    SegmentResult[] results = new SegmentResult[segments.size()];
    try {
      for (int i = 0; i < segments.size(); i++) {
        final int index = i;
        AnalysisSegment segment = segments.get(i);
        futures.add(completion.submit(() -> {
          try {
            return new SegmentResult(index, analysis.analyzeSegment(segment), null);
          } catch (RuntimeException failure) {
            return new SegmentResult(index, null, failure);
          }
        }));
      }
      onProgress.accept(Map.of("completed", completed, "total", total, "stage", "analysis"));
      for (int i = 0; i < segments.size(); i++) {
        SegmentResult result = completion.take().get();
        results[result.index] = result;
        onProgress.accept(Map.of("completed", ++completed, "total", total, "stage", "analysis"));
      }
      // 호출 완료 순서와 관계없이 원문 구간 순서대로 최신 프로필에 병합한다.
      for (int i = 0; i < segments.size(); i++) {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        AnalysisSegment segment = segments.get(i);
        if (failed.contains(segment.getSessionId())) continue;
        SegmentResult result = results[i];
        try {
          if (result.failure != null) throw result.failure;
          if (analysis.applySegment(email, segment, result.data)) analyzed.add(segment.getSessionId());
        } catch (RuntimeException failure) {
          failed.add(segment.getSessionId());
          log.error("owner_manual_analysis_failed ownerEmail={} sessionId={}", email, segment.getSessionId(), failure);
        }
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new CancellationException();
    } catch (ExecutionException failure) {
      throw new IllegalStateException("분석 작업을 완료하지 못했습니다.", failure.getCause());
    } finally {
      for (Future<SegmentResult> future : futures) if (!future.isDone()) future.cancel(true);
    }
    int analyzedSessions = analyzed.size();
    int failedSessions = failed.size();
    onProgress.accept(Map.of("completed", completed, "total", total, "stage", "assessment"));
    boolean assessmentFailed = false;
    try {
      assessments.assessIfChanged(email);
    } catch (RuntimeException failure) {
      assessmentFailed = true;
      log.error("owner_manual_assessment_failed ownerEmail={}", email, failure);
    }
    onProgress.accept(Map.of("completed", total, "total", total, "stage", "complete"));
    return Map.of("analyzedSessions", analyzedSessions, "failedSessions", failedSessions,
        "assessmentFailed", assessmentFailed);
  }

}
