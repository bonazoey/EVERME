package com.example.everme.service;

import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.dto.QueryResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OwnerDialogueTests {
  @Test
  void streamingResponseReturnsBeforeBackgroundAnalysisCompletes() throws Exception {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    Map<String, Object> response = Map.of("id", 42L);
    when(conversations.message(eq("owner"), isNull(), isNull(), isNull(), eq(List.of()),
        isNull(), any(), any())).thenReturn(response);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch finished = new CountDownLatch(1);
    doAnswer(call -> {
      started.countDown();
      assertTrue(release.await(5, TimeUnit.SECONDS));
      return null;
    }).when(analysis).analyzeCompletedContexts("owner", 42L);
    doAnswer(call -> { finished.countDown(); return null; }).when(assessments).assessIfChanged("owner");
    OwnerDialogueService service = new OwnerDialogueService(conversations, analysis, assessments);
    try {
      assertSame(response, assertTimeoutPreemptively(Duration.ofSeconds(2),
          () -> service.message("owner", new Sessions(), new SessionMessages(), delta -> {})));
      assertTrue(started.await(2, TimeUnit.SECONDS));
      assertEquals(1, finished.getCount());
    } finally {
      release.countDown();
    }
    assertTrue(finished.await(2, TimeUnit.SECONDS));
    InOrder order = inOrder(conversations, analysis, assessments);
    order.verify(conversations).synchronizeContext(42L);
    order.verify(analysis).analyzeCompletedContexts("owner", 42L);
    order.verify(assessments).assessIfChanged("owner");
  }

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
  void passesOnlyAnOwnersSuggestedQuestionToTheAiReply() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    when(assessments.suggestedQuestions("owner")).thenReturn(List.of("어떤 경험이 있었나요?"));
    when(conversations.message(eq("owner"), isNull(), isNull(), eq("지난여름에 다녀왔어"),
        eq(List.of("어떤 경험이 있었나요?")), eq("어떤 경험이 있었나요?"), isNull(), any()))
        .thenReturn(Map.of("id", 42L));
    SessionMessages message = new SessionMessages();
    message.setUserText("지난여름에 다녀왔어");

    new OwnerDialogueService(conversations, analysis, assessments).message(
        "owner", new Sessions(), message, "어떤 경험이 있었나요?", null, () -> false);

    verify(conversations).message(eq("owner"), isNull(), isNull(), eq("지난여름에 다녀왔어"),
        eq(List.of("어떤 경험이 있었나요?")), eq("어떤 경험이 있었나요?"), isNull(), any());
  }

  @Test
  void assessmentRunsAfterProfileAnalysis() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    DashboardAssessmentService assessments = mock(DashboardAssessmentService.class);
    Sessions session = new Sessions();
    SessionMessages message = new SessionMessages();
    Map<String, Object> response = Map.of("id", 42L);
    when(conversations.message(org.mockito.ArgumentMatchers.eq("owner"),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(List.of()),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.any())).thenReturn(response);
    OwnerDialogueService service = new OwnerDialogueService(conversations, analysis, assessments);
    assertSame(response, service.message("owner", session, message));
    InOrder order = inOrder(conversations, analysis, assessments);
    order.verify(assessments).suggestedQuestions("owner");
    order.verify(conversations).message(org.mockito.ArgumentMatchers.eq("owner"),
        org.mockito.ArgumentMatchers.eq(session.getSessionId()),
        org.mockito.ArgumentMatchers.eq(session.getTopic()),
        org.mockito.ArgumentMatchers.eq(message.getUserText()), org.mockito.ArgumentMatchers.eq(List.of()),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.any());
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
    when(conversations.message(org.mockito.ArgumentMatchers.eq("owner"),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(List.of()),
        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
        org.mockito.ArgumentMatchers.any())).thenReturn(response);
    doThrow(new IllegalStateException("LLM unavailable")).when(analysis).analyzeCompletedContexts("owner", 42L);
    assertSame(response, new OwnerDialogueService(conversations, analysis, assessments).message("owner", session, message));
    verify(assessments).suggestedQuestions("owner");
    verify(assessments, org.mockito.Mockito.never()).assessIfChanged("owner");
  }
}
