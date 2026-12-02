package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import com.example.everme.ai.OpenAiClient;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DashboardAssessmentTests {
  private ProfileDao dao;
  private Ai ai;
  private DashboardAssessmentService service;
  private Map<String, Object> domains;
  private MemberDataService records;
  private ProfileService profiles;
  private MessageDao messages;
  private Catalog catalog;
  private TransactionTemplate tx;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setup() throws Exception {
    catalog = Catalog.load(new ObjectMapper());
    profiles = mock(ProfileService.class);
    messages = mock(MessageDao.class);
    dao = mock(ProfileDao.class);
    ai = mock(Ai.class);
    records = mock(MemberDataService.class);
    tx = mock(TransactionTemplate.class);
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements", Map.of()));
    when(records.lockMember("owner")).thenReturn(Map.of("profile_version", 1L));
    doAnswer(call -> { ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class)); return null; })
        .when(tx).executeWithoutResult(any());
    doAnswer(call -> { ((CloneAssessments) call.getArgument(0)).setId(99L); return null; })
        .when(dao).insertCloneAssessment(any());
    domains = new LinkedHashMap<>();
    for (String domain : catalog.domains().keySet()) {
      domains.put(domain, new LinkedHashMap<>(Map.of("evidenceQuality", judgment(0),
          "contextualDiversity", judgment(0), "consistency", judgment(0), "explanation", "근거 부족",
          "evidence", List.of(), "missingInformation", List.of("구체적인 경험"), "suggestedQuestions", List.of("어떤 경험이 있나요?"))));
    }
    when(ai.structured(eq("analysis"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("domains", domains, "summaryProfile",
            Map.of("title", "요약", "description", "근거가 더 필요합니다.", "keywords", List.of())), "mock", 0, 0, 0));
    service = new DashboardAssessmentService(profiles, dao, messages, records, tx, ai, new AiSchemas(), catalog);
  }

  private Map<String, Object> judgment(int level) {
    return Map.of("level", level, "explanation", "평가 단계의 근거 설명");
  }

  @Test
  void suggestedQuestionsUsesOnlyMissingInformationQuestions() {
    CloneAssessments assessment = new CloneAssessments();
    assessment.setId(7L);
    CloneAssessmentDomains domain = new CloneAssessmentDomains();
    domain.setMissingInformation(List.of(
        Map.of("type", "missingInformation", "text", "경험이 부족함"),
        Map.of("type", "suggestedQuestion", "text", " 어떤 경험이 있었나요? "),
        Map.of("type", "suggestedQuestion", "text", "어떤 경험이 있었나요?")));
    when(dao.selectLatestCloneAssessment("owner")).thenReturn(assessment);
    when(dao.selectAllCloneAssessmentDomains(7L)).thenReturn(List.of(domain));

    assertEquals(List.of("어떤 경험이 있었나요?"), service.suggestedQuestions("owner"));
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> fixedCases() throws Exception {
    try (InputStream input = getClass().getResourceAsStream("/dashboard-assessment-cases.json")) {
      return new ObjectMapper().readValue(input, List.class);
    }
  }

  private void fixture(Map<String, Object> fixture) {
    String code = catalog.domains().get("emotion").getFirst();
    List<Map<String, Object>> sources = new ArrayList<>();
    List<String> ids = new ArrayList<>();
    for (Object text : (List<?>) fixture.get("messages")) {
      long id = sources.size() + 1L;
      ids.add(Long.toString(id));
      sources.add(Map.of("id", id, "user_text", text));
    }
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements",
        ids.isEmpty() ? Map.of() : Map.of(code, Map.of("sourceIds", ids, "score", 50))));
    when(messages.selectAllAssessmentSources(eq("owner"), anyList())).thenReturn(sources);
    verdict("emotion").put("evidence", ids.isEmpty() ? List.of() : List.of(Map.of("code", code, "sourceIds", ids)));
    verdict("emotion").put("evidenceQuality", judgment(((Number) fixture.get("quality")).intValue()));
    verdict("emotion").put("contextualDiversity", judgment(((Number) fixture.get("diversity")).intValue()));
    verdict("emotion").put("consistency", judgment(((Number) fixture.get("consistency")).intValue()));
  }

  @Test
  void fixedFixturesKeepRepeatedEventCoverageStable() throws Exception {
    List<CloneAssessmentDomains> saved = new ArrayList<>();
    doAnswer(call -> { saved.add(call.getArgument(0)); return null; }).when(dao).insertCloneAssessmentDomain(any());
    for (Map<String, Object> fixed : fixedCases()) {
      fixture(fixed);
      int before = saved.size();
      service.assessIfChanged("owner");
      assertEquals(7, saved.size() - before);
      assertEquals(((List<?>) fixed.get("messages")).isEmpty() ? 0 : 1, saved.get(before).getCoveredElementCount());
    }
    assertEquals(saved.get(7).getScore(), saved.get(14).getScore());
  }

  // 명시적으로 켰을 때만 실제 모델을 호출한다. DB는 모의 객체를 사용한다.
  @Test
  @EnabledIfEnvironmentVariable(named = "EVERME_RUN_LLM_EVAL", matches = "true")
  void liveFixedCasesHaveAtMostTenPointSpreadAcrossThreeRuns() throws Exception {
    String key = System.getenv("OPENAI_API_KEY");
    String model = System.getenv("EVERME_EVAL_MODEL");
    assertNotNull(key, "OPENAI_API_KEY is required");
    assertNotNull(model, "EVERME_EVAL_MODEL is required");
    String base = System.getenv().getOrDefault("EVERME_EVAL_API_BASE", "https://api.openai.com/v1");
    Ai live = OpenAiClient.standalone(new ObjectMapper(), key, base, model, model, model, "text-embedding-3-small");
    DashboardAssessmentService evaluator = new DashboardAssessmentService(profiles, dao, messages, records, tx,
        live, new AiSchemas(), catalog);
    List<CloneAssessmentDomains> saved = new ArrayList<>();
    doAnswer(call -> { saved.add(call.getArgument(0)); return null; }).when(dao).insertCloneAssessmentDomain(any());
    List<Map<String, Object>> report = new ArrayList<>();
    boolean accepted = true;
    BigDecimal repeated = BigDecimal.ZERO;
    BigDecimal concrete = BigDecimal.ZERO;
    for (Map<String, Object> fixed : fixedCases()) {
      fixture(fixed);
      saved.clear();
      for (int run = 0; run < 3; run++) evaluator.assessIfChanged("owner");
      for (int index = 0; index < 7; index++) {
        BigDecimal min = BigDecimal.valueOf(100), max = BigDecimal.ZERO;
        for (int run = 0; run < 3; run++) {
          BigDecimal score = saved.get(run * 7 + index).getScore();
          min = min.min(score);
          max = max.max(score);
        }
        report.add(Map.of("case", fixed.get("name"), "domain", saved.get(index).getDomain(),
            "min", min, "max", max, "spread", max.subtract(min)));
        if (max.subtract(min).compareTo(BigDecimal.TEN) > 0) accepted = false;
        if (index == 0 && "repeated-event".equals(fixed.get("name"))) repeated = max;
        if (index == 0 && "concrete-event".equals(fixed.get("name"))) concrete = min;
      }
    }
    Path output = Path.of("build/reports/dashboard-readiness-eval.json");
    Files.createDirectories(output.getParent());
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    assertTrue(accepted, "Model spread exceeds 10 points; inspect build/reports/dashboard-readiness-eval.json");
    assertTrue(repeated.compareTo(concrete) <= 0, "Repeating one event must not outperform a concrete event");
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> verdict(String domain) {
    return (Map<String, Object>) domains.get(domain);
  }

  private String supportEmotion() {
    String code = catalog.domains().get("emotion").getFirst();
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements",
        Map.of(code, Map.of("sourceIds", List.of("2", "1"), "score", 90))));
    when(messages.selectAllAssessmentSources(eq("owner"), anyList())).thenReturn(List.of(
        Map.of("id", 2L, "user_text", "A second independent event"),
        Map.of("id", 1L, "user_text", "A concrete event")));
    verdict("emotion").put("evidence", List.of(Map.of("code", code, "sourceIds", List.of("1", "2"))));
    return code;
  }

  @Test
  void fullCoverageAndHighestStagesProduceOneHundredIndependentOfTraitScores() {
    Map<String, Object> elements = new LinkedHashMap<>();
    List<Map<String, Object>> sources = new ArrayList<>();
    List<Object> evidence = new ArrayList<>();
    int index = 0;
    for (String code : catalog.domains().get("emotion")) {
      long id = ++index;
      elements.put(code, Map.of("sourceIds", List.of(Long.toString(id)), "score", index % 2 == 0 ? 100 : 0));
      sources.add(Map.of("id", id, "user_text", "Independent event " + id));
      evidence.add(Map.of("code", code, "sourceIds", List.of(Long.toString(id))));
    }
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements", elements));
    when(messages.selectAllAssessmentSources(eq("owner"), anyList())).thenReturn(sources);
    verdict("emotion").put("evidence", evidence);
    verdict("emotion").put("evidenceQuality", judgment(4));
    verdict("emotion").put("contextualDiversity", judgment(4));
    verdict("emotion").put("consistency", judgment(4));
    service.assessIfChanged("owner");
    ArgumentCaptor<CloneAssessmentDomains> rows = ArgumentCaptor.forClass(CloneAssessmentDomains.class);
    verify(dao, times(7)).insertCloneAssessmentDomain(rows.capture());
    assertEquals(new BigDecimal("100.00"), rows.getAllValues().getFirst().getScore());
    ArgumentCaptor<CloneAssessments> assessment = ArgumentCaptor.forClass(CloneAssessments.class);
    verify(dao).insertCloneAssessment(assessment.capture());
    assertEquals(new BigDecimal("14.29"), assessment.getValue().getOverallReadinessScore());
  }

  @Test
  @SuppressWarnings("unchecked")
  void computesCoverageWeightsMeanAndSortsSources() {
    supportEmotion();
    verdict("emotion").put("evidenceQuality", judgment(4));
    verdict("emotion").put("contextualDiversity", judgment(3));
    verdict("emotion").put("consistency", judgment(2));
    service.assessIfChanged("owner");
    ArgumentCaptor<CloneAssessmentDomains> rows = ArgumentCaptor.forClass(CloneAssessmentDomains.class);
    verify(dao, times(7)).insertCloneAssessmentDomain(rows.capture());
    CloneAssessmentDomains emotion = rows.getAllValues().getFirst();
    assertEquals("emotion", emotion.getDomain());
    assertEquals(new BigDecimal("62.50"), emotion.getScore());
    assertEquals(1, emotion.getCoveredElementCount());
    assertEquals(new BigDecimal("5"), ((Map<?, ?>) emotion.getCriterionResults().get("coverage")).get("score"));
    ArgumentCaptor<CloneAssessments> assessment = ArgumentCaptor.forClass(CloneAssessments.class);
    verify(dao).insertCloneAssessment(assessment.capture());
    assertEquals(new BigDecimal("8.93"), assessment.getValue().getOverallReadinessScore());
    List<Map<String, Object>> sources = (List<Map<String, Object>>) assessment.getValue().getInputSnapshot().get("sources");
    assertEquals("1", sources.getFirst().get("id"));
    assertTrue(assessment.getValue().getInputSnapshot().containsKey("policy"));
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void outputSchemaBindsElementCodesToOwnedLinkedSourceIds() {
    String first = catalog.domains().get("emotion").getFirst();
    String second = catalog.domains().get("emotion").get(1);
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements", Map.of(
        first, Map.of("sourceIds", List.of("1", "999")),
        second, Map.of("sourceIds", List.of("2")))));
    when(messages.selectAllAssessmentSources(eq("owner"), anyList())).thenReturn(List.of(
        Map.of("id", 2L, "user_text", "second event"), Map.of("id", 1L, "user_text", "first event")));
    service.assessIfChanged("owner");
    ArgumentCaptor<Map> inputs = ArgumentCaptor.forClass(Map.class);
    ArgumentCaptor<Map> schemas = ArgumentCaptor.forClass(Map.class);
    verify(ai).structured(eq("analysis"), anyString(), inputs.capture(), schemas.capture());
    Map<String, Object> allowed = (Map) inputs.getValue().get("allowedEvidence");
    assertEquals(List.of("1"), allowed.get(first));
    assertEquals(List.of("2"), allowed.get(second));
    Map<String, Object> domainProperties = com.example.everme.common.JsonUtils.map(
        com.example.everme.common.JsonUtils.path(schemas.getValue(), "properties", "domains", "properties"));
    List<Map<String, Object>> branches = (List) com.example.everme.common.JsonUtils.path(
        domainProperties, "emotion", "properties", "evidence", "items", "anyOf");
    assertEquals(2, branches.size());
    for (Map<String, Object> branch : branches) {
      List<String> codes = (List) com.example.everme.common.JsonUtils.path(branch, "properties", "code", "enum");
      Object ids = com.example.everme.common.JsonUtils.path(branch, "properties", "sourceIds", "items", "enum");
      assertEquals(allowed.get(codes.getFirst()), ids);
    }
    assertEquals(0, com.example.everme.common.JsonUtils.path(domainProperties, "values", "properties", "evidence", "maxItems"));
    assertEquals(0, com.example.everme.common.JsonUtils.path(domainProperties, "values", "properties", "evidenceQuality", "properties", "level", "maximum"));
  }

  @Test
  void oldPolicyIsReevaluatedWithoutChangingProfile() {
    CloneAssessments old = new CloneAssessments();
    old.setSourceProfileVersion(1L);
    old.setPolicyVersion("dashboard-readiness-v1");
    when(dao.selectLatestCloneAssessment("owner")).thenReturn(old);
    service.assessIfChanged("owner");
    verify(ai).structured(eq("analysis"), anyString(), anyMap(), anyMap());
    verify(dao).insertCloneAssessment(any());
  }

  @Test
  void rejectsMissingOrUnexpectedDomains() {
    domains.remove("emotion");
    domains.put("unknown", Map.of());
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void rejectsFractionalOrOutOfRangeStages() {
    for (Object level : List.of(-1, 5, 1.5)) {
      verdict("emotion").put("evidenceQuality", Map.of("level", level, "explanation", "test"));
      assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    }
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void rejectsDuplicateElementsAndSourceIds() {
    String code = supportEmotion();
    Map<String, Object> evidence = Map.of("code", code, "sourceIds", List.of("1"));
    verdict("emotion").put("evidence", List.of(evidence, evidence));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verdict("emotion").put("evidence", List.of(Map.of("code", code, "sourceIds", List.of("1", "1"))));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void rejectsForeignSourcesAndWrongElementDomain() {
    String code = supportEmotion();
    verdict("emotion").put("evidence", List.of(Map.of("code", code, "sourceIds", List.of("999"))));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verdict("emotion").put("evidence", List.of(Map.of("code", catalog.domains().get("values").getFirst(), "sourceIds", List.of("1"))));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void rejectsSourceNotLinkedToProfileElement() {
    String code = supportEmotion();
    when(profiles.snapshot("owner")).thenReturn(Map.of("version", 1L, "elements",
        Map.of(code, Map.of("sourceIds", List.of("1")))));
    verdict("emotion").put("evidence", List.of(Map.of("code", code, "sourceIds", List.of("2"))));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void rejectsMoreThanThreeQuestionsAndPreservesEarlierAssessmentOnModelFailure() {
    verdict("emotion").put("suggestedQuestions", List.of("a", "b", "c", "d"));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    when(ai.structured(eq("analysis"), anyString(), anyMap(), anyMap())).thenThrow(new IllegalStateException("unavailable"));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
    verify(dao, never()).insertCloneAssessmentDomain(any());
  }

  @Test
  void savesSevenDomainsAndDashboardSummaryTogether() {
    service.assessIfChanged("owner");
    ArgumentCaptor<CloneAssessments> assessment = ArgumentCaptor.forClass(CloneAssessments.class);
    verify(dao).insertCloneAssessment(assessment.capture());
    assertEquals(1L, assessment.getValue().getSourceProfileVersion());
    assertNotNull(assessment.getValue().getMetrics().get("summaryProfile"));
    assertNull(assessment.getValue().getReproductionScore());
    ArgumentCaptor<CloneAssessmentDomains> scores = ArgumentCaptor.forClass(CloneAssessmentDomains.class);
    verify(dao, times(7)).insertCloneAssessmentDomain(scores.capture());
    for (CloneAssessmentDomains domain : scores.getAllValues()) {
      assertEquals(99L, domain.getAssessmentId());
      assertEquals(0, domain.getScore().signum());
    }
  }

  @Test
  void completedVersionDoesNotCallLlmAgain() {
    CloneAssessments existing = new CloneAssessments();
    existing.setSourceProfileVersion(1L);
    existing.setPolicyVersion("dashboard-readiness-v2");
    when(dao.selectLatestCloneAssessment("owner")).thenReturn(existing);
    service.assessIfChanged("owner");
    verifyNoInteractions(ai);
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  @SuppressWarnings("unchecked")
  void rejectsScoresWithoutEvidence() {
    ((Map<String, Object>) domains.values().iterator().next()).put("evidenceQuality", judgment(3));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }

  @Test
  void doesNotPublishAssessmentForChangedProfile() {
    when(records.lockMember("owner")).thenReturn(Map.of("profile_version", 2L));
    assertThrows(RuntimeException.class, () -> service.assessIfChanged("owner"));
    verify(dao, never()).insertCloneAssessment(any());
  }
}
