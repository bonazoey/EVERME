package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.everme.dto.QueryResponse;
import com.example.everme.support.AnalysisSegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class AnalysisRefreshProgressTests {
  private final OwnerConversationService conversations = mock(OwnerConversationService.class);
  private final AnalysisService analysis = mock(AnalysisService.class);
  private final AssessmentService assessments = mock(AssessmentService.class);
  private final OwnerDialogueService service = new OwnerDialogueService(conversations, analysis, assessments);

  @Test
  void runsFourAnalysesConcurrentlyThenSavesInOrderAndAssessesOnce() throws Exception {
    when(conversations.batches("owner")).thenReturn(List.of(session(1L, "active")));
    List<AnalysisSegment> segments = new ArrayList<>();
    for (int i = 0; i < 6; i++) segments.add(segment(1L, i * 20));
    when(analysis.preparePendingSegments("owner", List.of(1L))).thenReturn(segments);
    CountDownLatch started = new CountDownLatch(4);
    CountDownLatch release = new CountDownLatch(1);
    when(analysis.analyzeSegment(any())).thenAnswer(call -> {
      started.countDown();
      if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
      return Map.of("observations", List.of());
    });
    when(analysis.applySegment(eq("owner"), any(), anyMap())).thenReturn(true);
    List<Map<String, Object>> events = new ArrayList<>();
    FutureTask<Map<String, Object>> task = new FutureTask<>(() -> service.refreshPending("owner", events::add));
    Thread worker = Thread.ofVirtual().start(task);
    try {
      assertTrue(started.await(3, TimeUnit.SECONDS), "Analysis calls must overlap");
      verify(analysis, times(4)).analyzeSegment(any());
      verify(analysis, never()).applySegment(anyString(), any(), anyMap());
      verifyNoInteractions(assessments);
      release.countDown();
      assertEquals(1, task.get(5, TimeUnit.SECONDS).get("analyzedSessions"));
      InOrder order = inOrder(analysis, assessments);
      for (AnalysisSegment segment : segments) order.verify(analysis).applySegment(eq("owner"), same(segment), anyMap());
      order.verify(assessments).assessIfChanged("owner");
      verify(assessments, times(1)).assessIfChanged("owner");
      assertEquals(7, events.get(0).get("total"));
      assertEquals(7, events.get(events.size() - 1).get("completed"));
      assertEquals("complete", events.get(events.size() - 1).get("stage"));
    } finally {
      release.countDown();
      worker.interrupt();
      service.shutdown();
    }
  }

  @Test
  void failedSegmentLeavesFollowingSegmentsOfThatSessionUncommitted() {
    AnalysisSegment first = segment(1L, 0);
    AnalysisSegment following = segment(1L, 20);
    AnalysisSegment other = segment(2L, 0);
    when(conversations.batches("owner")).thenReturn(List.of(session(1L, "active"), session(2L, "active"), session(3L, "saved")));
    when(analysis.preparePendingSegments("owner", List.of(1L, 2L))).thenReturn(List.of(first, following, other));
    when(analysis.analyzeSegment(first)).thenThrow(new IllegalStateException("test failure"));
    when(analysis.analyzeSegment(following)).thenReturn(Map.of());
    when(analysis.analyzeSegment(other)).thenReturn(Map.of());
    when(analysis.applySegment("owner", other, Map.of())).thenReturn(true);
    List<Map<String, Object>> events = new ArrayList<>();
    try {
      Map<String, Object> result = service.refreshPending("owner", events::add);
      verify(analysis, never()).applySegment(eq("owner"), same(following), anyMap());
      assertEquals(1, result.get("failedSessions"));
      assertEquals(1, result.get("analyzedSessions"));
      List<Object> completed = new ArrayList<>();
      for (Map<String, Object> event : events) completed.add(event.get("completed"));
      assertEquals(List.of(0, 1, 2, 3, 3, 4), completed);
      verify(assessments, times(1)).assessIfChanged("owner");
    } finally {
      service.shutdown();
    }
  }

  private AnalysisSegment segment(Long sessionId, int start) {
    return new AnalysisSegment(sessionId, start, start + 20, List.of(), Set.of(), List.of());
  }

  private QueryResponse.Session session(Long id, String status) {
    QueryResponse.Session session = new QueryResponse.Session();
    session.setId(id);
    session.setTurnCount(10);
    session.setStatus(status);
    return session;
  }
}
