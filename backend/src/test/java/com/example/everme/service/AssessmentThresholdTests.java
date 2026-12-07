package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.support.Catalog;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

class AssessmentThresholdTests {
  private final AnalysisService analysis = mock(AnalysisService.class);
  private final ProfileDao profiles = mock(ProfileDao.class);
  private final MessageDao messages = mock(MessageDao.class);
  private final Ai ai = mock(Ai.class);
  private final Catalog catalog = mock(Catalog.class);
  private final AssessmentService service = new AssessmentService(analysis, profiles, messages,
      mock(MemberDataService.class), mock(TransactionTemplate.class), ai, mock(AiSchemas.class), catalog);

  @Test
  void manualRefreshRegistersPersistentWorkWithoutRunningModels() {
    OwnerConversationService conversations = mock(OwnerConversationService.class);
    AnalysisService analysis = mock(AnalysisService.class);
    AssessmentService assessments = mock(AssessmentService.class);
    AnalysisJobService jobs = mock(AnalysisJobService.class);
    when(jobs.register("owner", false)).thenReturn(java.util.Map.of("jobId", "1", "status", "running"));
    OwnerDialogueService service = new OwnerDialogueService(jobs);
    assertEquals("1", service.refreshPending("owner").get("jobId"));
    verify(jobs).register("owner", false);
    verifyNoInteractions(analysis, assessments);
  }

  @Test
  void assessmentBoundariesIncludeRemainderAndCrossSessionPairs() {
    for (int[] example : new int[][] {{0,14,0},{0,20,1},{0,54,1},{0,111,1},{0,128,2},{0,154,2},{7,13,1},{7,33,1},{11,89,1},{11,109,2}}) {
      java.util.List<com.example.everme.support.AnalysisSegment> input = new java.util.ArrayList<>();
      int first = Math.min(9, example[1]);
      input.add(segment(1L, first));
      input.add(segment(2L, example[1] - first));
      var parts = AnalysisJobService.split(input, example[0]);
      int pending = example[0], evaluations = 0, pairs = 0;
      for (var part : parts) {
        assertTrue(part.getTurns().size() <= 20);
        pending += part.getTurns().size();
        pairs += part.getTurns().size();
        assertTrue(pending <= 100);
        if (pending == 100) { evaluations++; pending = 0; }
      }
      if (pending >= 20) { evaluations++; pending = 0; }
      assertEquals(example[1], pairs);
      assertEquals(example[2], evaluations);
      assertEquals(AnalysisJobService.assessmentCount(example[0] + example[1]), evaluations);
      int tail = (example[0] + example[1]) % 100;
      assertEquals(tail < 20 ? tail : 0, pending);
    }
  }

  private com.example.everme.support.AnalysisSegment segment(Long session, int count) {
    java.util.List<java.util.Map<String,Object>> turns = new java.util.ArrayList<>();
    java.util.List<Object> sources = new java.util.ArrayList<>();
    java.util.Set<String> ids = new java.util.HashSet<>();
    for (int i = 0; i < count; i++) {
      String id = session + ":" + i;
      turns.add(java.util.Map.of("id", id, "user_text", "text " + id));
      sources.add(java.util.Map.of("id", id, "text", "text " + id));
      ids.add(id);
    }
    return new com.example.everme.support.AnalysisSegment(session, 0, count, turns, ids, sources);
  }
  @ParameterizedTest
  @ValueSource(ints = {0, 1, 19})
  void initialAssessmentSkipsFewerThanTwentyAnalyzedPairs(int count) {
    setup(count);
    service.assessIfChanged("owner");
    verifyNoInteractions(ai);
  }

  @Test
  void twentiethPairAllowsInitialLlmAssessment() {
    setup(20);
    RuntimeException reachedLlm = new IllegalStateException("LLM boundary reached");
    when(ai.structured(anyString(), anyString(), anyMap(), any(), anyMap())).thenThrow(reachedLlm);
    assertSame(reachedLlm, assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner")));
  }

  @Test
  void subsequentAssessmentCountsOnlyNewIdsAcrossSessions() {
    CloneAssessments latest = new CloneAssessments();
    latest.setInputSnapshot(Map.of("analyzedSourceIds", List.of("1", "2", "3")));
    Set<String> ids = new HashSet<>(List.of("1", "2", "3"));
    for (int i = 4; i <= 22; i++) ids.add(Integer.toString(i));
    assertEquals(19, service.newPairCount(ids, latest));
    ids.add("23");
    assertEquals(20, service.newPairCount(ids, latest));
    ids.remove("1");
    assertEquals(20, service.newPairCount(ids, latest));
  }

  @Test
  void legacyAssessmentDoesNotTreatOldEvidenceAsNew() {
    CloneAssessments latest = new CloneAssessments();
    latest.setInputSnapshot(Map.of("sources", List.of(Map.of("id", "99"))));
    assertEquals(1, service.newPairCount(Set.of("1", "2", "99", "100"), latest));
  }

  private void setup(int count) {
    when(analysis.getProfileSnapshot("owner")).thenReturn(Map.of("version", 1L, "elements", Map.of()));
    List<Map<String, Object>> rows = new ArrayList<>();
    for (int i = 1; i <= count; i++) rows.add(Map.of("id", Integer.toString(i)));
    when(messages.selectAllSavedSources("owner")).thenReturn(rows);
    when(ai.models()).thenReturn(Map.of());
    when(catalog.getElementCodes()).thenReturn(Set.of());
    when(catalog.buildAnalysisDocument()).thenReturn(Map.of());
  }
}
