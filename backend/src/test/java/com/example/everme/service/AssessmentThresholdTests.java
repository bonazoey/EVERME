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
    when(ai.structured(anyString(), anyString(), anyMap(), any())).thenThrow(reachedLlm);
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
