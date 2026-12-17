package com.example.everme.conversation.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Set;
import com.example.everme.exception.ApiException;
import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.clone.support.Catalog;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.chat.model.ToolContext;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyString;
import com.example.everme.conversation.service.ConversationKnowledgeService;
import com.example.everme.conversation.service.ViewerConversationService;
import org.springframework.ai.document.Document;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 예측 질문의 판단 후보가 합 100의 추정 비율로 정리되고, 제공하지 않은 근거는 지워지는지 확인한다.
class AnswerCandidatesTests {
    @Test
    void choiceQuestionRoutesToInferenceWithoutDisablingRecordSearch() {
        Ai model = mock(Ai.class);
        Ai.Result decision = new Ai.Result();
        decision.setData(Map.of("needsContext", false, "requiresInference", true));
        when(model.structured(any(), any(), any(), any())).thenReturn(decision);
        SearchPlan plan = SearchPlan.prepareForViewer(model, new AiSchemas(), "어떤 선택을 할 것 같아?", Map.of(), () -> false);
        assertTrue(plan.requiresInference());
        assertTrue(!plan.askBack());
        plan.useRetryQuery("보완 검색어");
        assertTrue(plan.requiresInference());
        KnowledgeToolSession session = new KnowledgeToolSession(() -> plan);
        session.searchPlan();
        ToolCallback search = mock(ToolCallback.class);
        when(search.getToolDefinition()).thenReturn(ToolDefinition.builder()
            .name("searchOwnerRecords").description("test").inputSchema("{}").build());
        session.registerTool(search);
        assertTrue(session.tools().containsKey("searchOwnerRecords"));
        verify(model, times(1)).structured(any(), any(), any(), any());
    }

    @Test
    void recordedFactQuestionDoesNotForceChoiceInference() {
        Ai model = mock(Ai.class);
        Ai.Result decision = new Ai.Result();
        decision.setData(Map.of("needsContext", false, "requiresInference", false));
        when(model.structured(any(), any(), any(), any())).thenReturn(decision);
        SearchPlan plan = SearchPlan.prepareForViewer(model, new AiSchemas(), "이미 정한 선택이 뭐였어?",
            Map.of("recent", List.of(Map.of("id", "recent:1", "content", "앞선 문답"))), () -> false);
        assertTrue(!plan.requiresInference());
        assertTrue(!plan.askBack());
    }

    @Test
    void archiveTransitionBindsJsonReasonToJavaParameter() throws Exception {
        assertTrue(CloneTools.class.getMethod("requestLongTermMemory", String.class, ToolContext.class)
            .getParameters()[0].isNamePresent(), "툴 메소드 파라미터 이름이 컴파일 결과에 없습니다.");
        ConversationKnowledgeService retrieval = mock(ConversationKnowledgeService.class);
        CloneTools tools = new CloneTools(null, mock(Catalog.class), new AiSchemas(), retrieval);
        SearchPlan plan = SearchPlan.prepareForViewer(mock(Ai.class), new AiSchemas(), "질문", Map.of(), () -> false);
        KnowledgeToolSession session = tools.createKnowledgeToolSession("owner", "viewer", 1L, 4, true, () -> plan);
        session.searchedOwner(List.of(Map.of("id", "1")));
        assertTrue(!session.tools().containsKey("searchLongTermMemory"));
        String result = session.tools().get("requestLongTermMemory")
            .call("{\"reason\":\"Need original evidence beyond recent messages\"}");
        assertTrue(result.contains("\"allowed\":true"), result);
        assertTrue(session.tools().containsKey("searchLongTermMemory"));
    }

  @Test
  void retryQueriesRequireInsufficientEvidenceAndAreDistinctAndBounded() {
    ViewerConversationService service = mock(ViewerConversationService.class);
    assertEquals(List.of(), ReflectionTestUtils.invokeMethod(service, "validateRetryQueries",
        Map.of("sufficient", true, "queries", List.of("다른 검색어")), "첫 질문"));
    assertEquals(List.of("도윤 연락 문제"),
        ReflectionTestUtils.invokeMethod(service, "validateRetryQueries",
            Map.of("sufficient", false, "queries", List.of("첫 질문", " ", 1, "가".repeat(1001),
                " 도윤 연락 문제 ", "도윤 연락 문제", "서운했던 마음의 변화", "추가 검색어")), "첫 질문"));
  }

  @Test
  void retrySearchUsesNewQueryInsteadOfCachedFirstResults() {
    AiSchemas schemas = new AiSchemas();
    SearchPlan plan = SearchPlan.prepareForViewer(mock(Ai.class), schemas,
        "서운했던 마음", Map.of(), () -> false);
    KnowledgeToolSession session = new KnowledgeToolSession(() -> plan);
    assertEquals("first", session.invoke("searchOwnerRecords", "{}", () -> "first"));
    assertEquals("first", session.invoke("searchOwnerRecords", "{}", () -> "wrong"));
    plan.useRetryQuery("도윤 연락 문제 이후 마음의 변화");
    assertEquals("second", session.invoke("searchOwnerRecords", "{}", () -> "second"));
    assertEquals("second", session.invoke("searchOwnerRecords", "{}", () -> "wrong"));
    assertThrows(IllegalArgumentException.class, () -> plan.useRetryQuery(" "));
  }

  @Test
  void serverPagesAdvanceAndRetryQueryStartsFromFirstPage() {
    SearchPlan plan = SearchPlan.prepareForViewer(mock(Ai.class), new AiSchemas(), "첫 질문", Map.of(), () -> false);
    KnowledgeToolSession session = new KnowledgeToolSession(() -> plan);
    ToolCallback tool = mock(ToolCallback.class);
    when(tool.getToolDefinition()).thenReturn(ToolDefinition.builder()
        .name("searchOwnerRecords").description("test").inputSchema("{}").build());
    session.registerTool(tool);
    String next = session.createCursor("first", 8);
    String third = session.createCursor("first", 16);
    session.invoke("searchOwnerRecords", "{}", () -> {
      assertEquals(0, session.resolveCursorOffset(session.nextSearchCursor("searchOwnerRecords"), "first"));
      return "[{\"nextCursor\":\"" + next + "\",\"hasNext\":true}]";
    });
    session.invoke("searchOwnerRecords", "{}", () -> {
      assertEquals(8, session.resolveCursorOffset(session.nextSearchCursor("searchOwnerRecords"), "first"));
      return "[{\"nextCursor\":\"" + third + "\",\"hasNext\":true}]";
    });
    session.invoke("searchOwnerRecords", "{}", () -> {
      assertEquals(16, session.resolveCursorOffset(session.nextSearchCursor("searchOwnerRecords"), "first"));
      return "[]";
    });
    assertTrue(!session.tools().containsKey("searchOwnerRecords"));
    assertTrue(session.invoke("searchOwnerRecords", "{}", () -> {
      throw new AssertionError("끝난 검색을 다시 실행함");
    }).contains("\"searchComplete\":true"));
    plan.useRetryQuery("보완 검색어");
    assertTrue(session.tools().containsKey("searchOwnerRecords"));
    session.invoke("searchOwnerRecords", "{}", () -> {
      assertEquals("", session.nextSearchCursor("searchOwnerRecords"));
      return "[]";
    });
    KnowledgeToolSession anotherRequest = new KnowledgeToolSession(() -> plan);
    assertEquals("", anotherRequest.nextSearchCursor("searchOwnerRecords"));
  }

  @Test
  void toolInjectsServerPageWithoutModelCursor() {
    ConversationKnowledgeService retrieval = mock(ConversationKnowledgeService.class);
    CloneTools tools = spy(new CloneTools(null, mock(Catalog.class), new AiSchemas(), retrieval));
    SearchPlan plan = SearchPlan.prepareForViewer(mock(Ai.class), new AiSchemas(), "질문", Map.of(), () -> false);
    KnowledgeToolSession session = tools.createKnowledgeToolSession("owner", "viewer", 1L, 4, true, () -> plan);
    String next = session.createCursor("query", 8);
    List<String> receivedCursors = new ArrayList<>();
    doAnswer(invocation -> {
      String cursor = invocation.getArgument(0);
      receivedCursors.add(cursor);
      return cursor.isBlank() ? List.of(Map.of("nextCursor", next, "hasNext", true)) : List.of();
    }).when(tools).searchOwnerRecords(anyString(), any(ToolContext.class));
    ToolCallback search = session.tools().get("searchOwnerRecords");
    assertTrue(!search.getToolDefinition().inputSchema().contains("cursor"));
    assertTrue(search.call("{\"cursor\":\"invented\"}").contains("\"invalidArguments\":true"));
    search.call("{}");
    search.call("{}");
    assertTrue(search.call("{}").contains("\"searchComplete\":true"));
    assertEquals(List.of("", next), receivedCursors);
    verify(retrieval, times(4)).requireAccess("owner", "viewer", 4);
  }

  @Test
  void redundantCandidateReviewRequiresMultipleCandidatesAndProvidedEvidence() {
    ViewerConversationService service = mock(ViewerConversationService.class);
    List<Object> candidates = List.of(
        candidate("설명을 듣고 치료를 고려할 것 같아.", 60, List.of("decision.example")),
        candidate("가족을 생각하며 치료를 고려할 것 같아.", 40, List.of("decision.example")));
    List<Object> sources = List.of(Map.of("id", "decision.example", "type", "PROFILE"));
    Map<String, Object> issue = Map.of("type", "REDUNDANT_CANDIDATES", "claimIndex", 0,
        "description", "두 후보는 치료 고려라는 같은 선택이고 이유만 다름", "evidenceIds", List.of("decision.example"));
    Map<String, Object> review = Map.of("needsRevision", true, "issues", List.of(issue));
    assertEquals(List.of(issue), ReflectionTestUtils.invokeMethod(service, "validateReviewIssues",
        review, Map.of("candidates", candidates), sources));
    assertThrows(IllegalArgumentException.class, () -> ReflectionTestUtils.invokeMethod(service,
        "validateReviewIssues", review, Map.of("candidates", List.of(candidates.get(0))), sources));
    assertThrows(IllegalArgumentException.class, () -> ReflectionTestUtils.invokeMethod(service,
        "validateReviewIssues", review, Map.of("candidates", candidates), List.of()));
  }

  @Test
  void emptyCandidatesPreserveSoleInferredPosition() {
    Map<String, Object> answer = AnswerClaims.normalize(new java.util.LinkedHashMap<>(Map.of(
        "stage", "MEMORY", "claims", List.of(Map.of("type", "INFERENCE", "text", "키울 것 같아.",
            "evidenceIds", List.of("memory:1"))),
        "candidates", List.of(),
        "uncertainty", Map.of("level", "MODERATE", "note", "여건에 따라 달라질 것 같아."))), evidence);
    assertTrue((Boolean) answer.get("inferred"));
    assertTrue(((List<?>) answer.get("candidates")).isEmpty());
    assertEquals("키울 것 같아.", answer.get("answer"));
  }

  @Test
  void acceptsProvidedProfileWithOrWithoutOwnerRecordsButRejectsUnprovidedCodes() {
    ViewerConversationService service = mock(ViewerConversationService.class);
    evidence.add("PROFILE", "decision.example", Map.of("definition", Map.of("label", "판단"),
        "value", Map.of("score", 70, "weight", 10)));
    Map<String, Object> inference = Map.of("type", "INFERENCE", "text", "설명을 듣고 판단할 것 같아.",
        "evidenceIds", List.of("decision.example"));
    for (boolean mixed : List.of(false, true)) {
      List<Object> claims = new ArrayList<>();
      claims.add(inference);
      if (mixed) claims.add(Map.of("type", "FACT", "text", "동물을 좋아해.",
          "evidenceIds", List.of("memory:1")));
      Map<String, Object> answer = Map.of("stage", "PROFILE", "claims", claims, "reason", "성향과 기록을 근거로 예상했어.",
          "uncertainty", Map.of("level", "MODERATE", "note", "판단 조건에 따라 달라질 것 같아."));
      Map<String, Object> validated = ReflectionTestUtils.invokeMethod(service, "validateViewerAnswer",
          answer, evidence, Set.of("decision.example", "memory:1"), Set.of("memory:1"),
          Set.of("decision.example"), mixed, true, 1L);
      assertEquals(true, validated.get("inferred"));
      assertEquals("PROFILE", validated.get("stage"));
      assertEquals(mixed ? 2 : 1, ((List<?>) evidence.buildProvenance(validated).get("sources")).size());
      assertThrows(ApiException.class, () ->
          ReflectionTestUtils.invokeMethod(service, "validateViewerAnswer", answer, evidence,
              Set.of("memory:1"), Set.of("memory:1"), Set.of(), mixed, false, 1L));
    }
    Map<String, Object> notes = Map.of("stage", "CHAT_CONTEXT",
        "claims", List.of(Map.of("type", "NOTE", "text", "궁금한 걸 물어봐.", "evidenceIds", List.of())),
        "reason", "짧은 인사야.", "uncertainty", Map.of("level", "CERTAIN", "note", ""));
    Map<String, Object> greeting = ReflectionTestUtils.invokeMethod(service, "validateViewerAnswer",
        notes, evidence, Set.of("decision.example"), Set.of(), Set.of("decision.example"),
        false, true, 1L);
    assertEquals("CHAT_CONTEXT", greeting.get("stage"));
    Map<String, Object> issue = Map.of("type", "MISSING_INFERENCE", "claimIndex", 0,
        "description", "제공된 성향으로 예상 입장을 보완", "evidenceIds", List.of("decision.example"));
    assertEquals(List.of(issue), ReflectionTestUtils.invokeMethod(service, "validateReviewIssues",
        Map.of("needsRevision", true, "issues", List.of(issue)), notes, evidence.snapshotSources()));
  }

  @Test
  void stabilizesArchivedCandidatesBeforeContextExpansion() {
    Document missing = Document.builder().id("1").text("missing").build();
    Document ten = Document.builder().id("10").text("ten").score(0.8).build();
    Document two = Document.builder().id("2").text("two").score(0.8).build();
    Document best = Document.builder().id("3").text("best").score(0.9).build();
    for (int i = 0; i < 4; i++) {
      List<Document> records = new ArrayList<>(i % 2 == 0
          ? List.of(missing, ten, best, two) : List.of(two, best, ten, missing));
      ReflectionTestUtils.invokeMethod(ConversationKnowledgeService.class, "sortArchivedCandidates", records);
      assertEquals(List.of(best, two, ten, missing), records);
    }
  }

  @Test
  void preservesFirstPositionWhileReplacingDuplicateWithCompleteRecord() {
    KnowledgeResults records = new KnowledgeResults();
    records.add(List.of(Map.of("id", "1", "truncated", true, "content", "short"),
        Map.of("id", "2", "content", "other")), null);
    records.add(List.of(Map.of("id", "1", "content", "complete")), null);
    assertEquals(List.of(Map.of("id", "1", "content", "complete"),
        Map.of("id", "2", "content", "other")), records.getRecords());
  }

  @Test
  void validatesMissingInferenceAgainstProvidedOwnerEvidence() {
    ViewerConversationService service = mock(ViewerConversationService.class);
    Map<String, Object> draft = Map.of("claims", List.of());
    List<Object> sources = List.of(Map.of("id", "1", "type", "SESSION_RAG"));
    Map<String, Object> issue = Map.of("type", "MISSING_INFERENCE", "claimIndex", 0,
        "description", "조건부 판단 누락", "evidenceIds", List.of("1"));
    Map<String, Object> review = Map.of("needsRevision", true, "issues", List.of(issue));
    assertEquals(List.of(issue), ReflectionTestUtils.invokeMethod(service, "validateReviewIssues", review, draft, sources));
    assertThrows(IllegalArgumentException.class, () ->
        ReflectionTestUtils.invokeMethod(service, "validateReviewIssues", review, draft, List.of()));
    Map<String, Object> wrongIndex = new java.util.LinkedHashMap<>(issue);
    wrongIndex.put("claimIndex", 1);
    assertThrows(IllegalArgumentException.class, () ->
        ReflectionTestUtils.invokeMethod(service, "validateReviewIssues",
            Map.of("needsRevision", true, "issues", List.of(wrongIndex)), draft, sources));
  }

  private AnswerEvidence evidence;

  @BeforeEach
  void setup() {
    evidence = new AnswerEvidence();
    evidence.add("MEMORY", "memory:1", Map.of("content", "동물을 좋아해"));
    evidence.add("MEMORY", "memory:2", Map.of("content", "비둘기가 혐오스러워"));
  }

  private static Map<String, Object> candidate(String answer, int probability, List<String> ids) {
    return Map.of("answer", answer, "probability", probability, "reasoning", "이유", "evidenceIds", ids);
  }

  @Test
  void normalizesProbabilitiesToHundredAndSortsHighestFirst() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("판단하기 어려워", 30, List.of("memory:2")),
        candidate("키울 것 같아", 40, List.of("memory:1")),
        candidate("안 키울 것 같아", 20, List.of("memory:2"))), evidence);
    assertEquals(3, result.size());
    int sum = 0;
    for (Object item : result) sum += (int) ((Map<?, ?>) item).get("probability");
    assertEquals(100, sum);
    assertEquals("키울 것 같아", ((Map<?, ?>) result.get(0)).get("answer"));
    // 40/90→44, 30/90→33, 20/90→22로 합 99라 남는 1을 가장 높은 후보에 더한다.
    assertEquals(45, ((Map<?, ?>) result.get(0)).get("probability"));
  }

  @Test
  void dropsUnknownEvidenceAndSingleCandidate() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("키울 것 같아", 70, List.of("memory:1", "memory:99")),
        candidate("안 키울 것 같아", 30, List.of("viewer:5"))), evidence);
    assertEquals(List.of("memory:1"), ((Map<?, ?>) result.get(0)).get("evidenceIds"));
    assertEquals(List.of(), ((Map<?, ?>) result.get(1)).get("evidenceIds"));
    // 비교할 후보가 하나뿐이면 보여주지 않는다.
    assertTrue(AnswerClaims.candidates(List.of(candidate("키울 것 같아", 80, List.of("memory:1"))), evidence).isEmpty());
    assertTrue(AnswerClaims.candidates(List.of(), evidence).isEmpty());
  }

  @Test
  void splitsEvenlyWhenAllProbabilitiesAreZero() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("가", 0, List.of()), candidate("나", 0, List.of()), candidate("다", 0, List.of())), evidence);
    int sum = 0;
    for (Object item : result) sum += (int) ((Map<?, ?>) item).get("probability");
    assertEquals(100, sum);
  }
}
