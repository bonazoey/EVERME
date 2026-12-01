package com.example.everme.service;

import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import java.util.List;
import java.util.Map;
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
  public Map<String, Object> message(String email, Sessions session, SessionMessages message) {
    Map<String, Object> response = conversations.message(email, session, message);
    Long id = ((Number) response.get("id")).longValue();
    try {
      analysis.analyzeCompletedContexts(email, id);
      assessments.assessIfChanged(email);
    } catch (RuntimeException failure) {
      log.error("owner_analysis_deferred ownerEmail={} sessionId={}", email, id, failure);
    }
    return response;
  }

  public List<QueryResponse.Session> batches(String email) {
    return conversations.batches(email);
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

  public Map<String, Object> batch(String email, Long id) {
    return conversations.batch(email, id);
  }
}
