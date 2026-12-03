package com.example.everme.service;

import java.util.ArrayList;

import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.SessionMessages;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 일반 사용자 메시지 저장 후 20쌍 분석·프로필 반영·대시보드 평가를 순서대로 실행한다.
@Service
@Profile("!clone-lab")
public class OwnerDialogueService {
  private static final Logger log = LoggerFactory.getLogger(OwnerDialogueService.class);
  private final OwnerConversationService conversations;
  private final AnalysisService analysis;
  private final DashboardAssessmentService assessments;

  public OwnerDialogueService(OwnerConversationService conversations, AnalysisService analysis, DashboardAssessmentService assessments) {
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

  // 본인 미분석 세션을 차례로 반영한 뒤 누적 프로필을 한 번 평가한다.
  public Map<String, Object> refreshPending(String email) {
    int analyzedSessions = 0;
    int failedSessions = 0;
    for (QueryResponse.Session session : conversations.batches(email)) {
      if (session.getTurnCount() == null || session.getTurnCount() == 0
          || "saved".equals(session.getStatus())) continue;
      try {
        if (analysis.analyzePendingContexts(email, session.getId()) > 0) analyzedSessions++;
      } catch (RuntimeException failure) {
        failedSessions++;
        log.error("owner_manual_analysis_failed ownerEmail={} sessionId={}", email, session.getId(), failure);
      }
    }
    boolean assessmentFailed = false;
    try {
      assessments.assessIfChanged(email);
    } catch (RuntimeException failure) {
      assessmentFailed = true;
      log.error("owner_manual_assessment_failed ownerEmail={}", email, failure);
    }
    return Map.of("analyzedSessions", analyzedSessions, "failedSessions", failedSessions,
        "assessmentFailed", assessmentFailed);
  }

}
