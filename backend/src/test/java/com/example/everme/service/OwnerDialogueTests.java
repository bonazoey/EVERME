package com.example.everme.service;

import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.dto.QueryResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnerDialogueTests {
  @Test
  void manualRefreshAnalyzesPendingSessionsAndEvaluatesOnceAfterwards() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    when(conversations.batches("owner")).thenReturn(List.of(session(1L, "generated", 7),
        session(2L, "saved", 20), session(3L, "analyzed", 5), session(4L, "generated", 0)));
    when(analysis.analyzePendingContexts("owner", 1L)).thenReturn(7);
    when(analysis.analyzePendingContexts("owner", 3L)).thenReturn(5);
    Map<String, Object> response = new OwnerDialogueService(conversations, analysis, assessments).refreshPending("owner");
    assertEquals(2, response.get("analyzedSessions"));
    assertEquals(0, response.get("failedSessions"));
    InOrder order = inOrder(analysis, assessments);
    order.verify(analysis).analyzePendingContexts("owner", 1L);
    order.verify(analysis).analyzePendingContexts("owner", 3L);
    order.verify(assessments).assessIfChanged("owner");
    verify(analysis, never()).analyzePendingContexts("owner", 2L);
    verify(analysis, never()).analyzePendingContexts("owner", 4L);
  }

  @Test
  void manualRefreshReportsFailuresAndKeepsProcessingOtherSessions() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    when(conversations.batches("owner")).thenReturn(List.of(session(1L, "generated", 7), session(2L, "generated", 3)));
    when(analysis.analyzePendingContexts("owner", 1L)).thenThrow(new IllegalStateException("LLM failure"));
    when(analysis.analyzePendingContexts("owner", 2L)).thenReturn(3);
    doThrow(new IllegalStateException("assessment failure")).when(assessments).assessIfChanged("owner");
    Map<String, Object> response = new OwnerDialogueService(conversations, analysis, assessments).refreshPending("owner");
    assertEquals(1, response.get("analyzedSessions"));
    assertEquals(1, response.get("failedSessions"));
    assertEquals(true, response.get("assessmentFailed"));
  }

  private QueryResponse.Session session(Long id, String status, int count) {
    QueryResponse.Session session = new QueryResponse.Session();
    session.setId(id);
    session.setStatus(status);
    session.setTurnCount(count);
    return session;
  }

  @Test
  void assessmentRunsAfterProfileAnalysis() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    Sessions session = new Sessions();
    SessionMessages message = new SessionMessages();
    Map<String, Object> response = Map.of("id", 42L);
    when(conversations.message("owner", session, message)).thenReturn(response);
    OwnerDialogueService service = new OwnerDialogueService(conversations, analysis, assessments);
    assertSame(response, service.message("owner", session, message));
    InOrder order = inOrder(conversations, analysis, assessments);
    order.verify(conversations).message("owner", session, message);
    order.verify(analysis).analyzeCompletedContexts("owner", 42L);
    order.verify(assessments).assessIfChanged("owner");
  }

  @Test
  void failedAnalysisDoesNotFailSavedMessageOrRunAssessment() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    Sessions session = new Sessions();
    SessionMessages message = new SessionMessages();
    Map<String, Object> response = Map.of("id", 42L);
    when(conversations.message("owner", session, message)).thenReturn(response);
    doThrow(new IllegalStateException("LLM unavailable")).when(analysis).analyzeCompletedContexts("owner", 42L);
    assertSame(response, new OwnerDialogueService(conversations, analysis, assessments).message("owner", session, message));
    verifyNoInteractions(assessments);
  }
}
