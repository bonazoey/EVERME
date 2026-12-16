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
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.EvidenceDao;
import com.example.everme.member.support.MemberInformation;
import com.example.everme.member.service.MemberDataService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.ai.vectorstore.SearchRequest;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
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
  void memberInformationFiltersPrivateFieldsAndSupportsCitedFacts() {
    Map<String, Object> stored = Map.of("basicFacts", Map.of("name", "박서연", "occupation", "도서관 담당자",
            "phone", "excluded"), "overview", "private overview", "overviewLevel", "L4",
        "relationships", List.of(Map.of("name", "김유나", "relationToOwner", "딸"),
            Map.of("name", "비공개 인물", "level", "L4")), "keyMemories", List.of("private memory"));
    Map<String, Object> publicInformation = MemberInformation.visible(stored, 1);
    assertEquals(Map.of("basicFacts", Map.of("name", "박서연")), publicInformation);
    Map<String, Object> personalInformation = MemberInformation.visible(stored, 2);
    assertEquals(List.of(Map.of("name", "김유나", "relationToOwner", "딸")), personalInformation.get("relationships"));
    assertTrue(!personalInformation.containsKey("overview") && !personalInformation.containsKey("keyMemories"));
    AnswerEvidence informationEvidence = new AnswerEvidence();
    informationEvidence.add("MEMBER_INFORMATION", "member-information", Map.of("memberInformation", personalInformation));
    Map<String, Object> answer = AnswerClaims.normalize(new java.util.LinkedHashMap<>(Map.of("stage", "SESSION_RAG",
        "claims", List.of(Map.of("type", "FACT", "text", "유나는 딸이야.", "evidenceIds", List.of("member-information"))),
        "uncertainty", Map.of("level", "CERTAIN", "note", ""),
        "reason", "저장된 가족 관계를 확인했어.")), informationEvidence);
    assertEquals("FACT", ((Map<?, ?>) ((List<?>) answer.get("claims")).getFirst()).get("type"));
    informationEvidence.buildProvenance(answer);
  }

  @Test
  void editedMemberInformationIsRemovedWhenEvidenceIsRevalidated() throws Exception {
    ConversationKnowledgeService service = mock(ConversationKnowledgeService.class, CALLS_REAL_METHODS);
    MemberDataService members = mock(MemberDataService.class);
    ObjectMapper mapper = new ObjectMapper();
    ReflectionTestUtils.setField(service, "members", members);
    ReflectionTestUtils.setField(service, "json", mapper);
    doNothing().when(service).requireAccess("owner", "viewer", 2);
    Map<String, Object> information = Map.of("basicFacts", Map.of("name", "박서연"));
    when(members.requireMember("owner")).thenReturn(Map.of("information", mapper.writeValueAsString(information)));
    List<Object> sources = List.of(Map.of("id", "member-information", "type", "MEMBER_INFORMATION",
        "memberInformation", information));
    assertEquals(1, service.revalidateReliabilitySources("owner", "viewer", 2, sources).size());
    when(members.requireMember("owner")).thenReturn(Map.of("information", "{}"));
    assertEquals(List.of(), service.revalidateReliabilitySources("owner", "viewer", 2, sources));
  }

  @Test
  void archivePagesKeepCandidateOrderAndBindCursorsToQuery() {
    ConversationKnowledgeService service = mock(ConversationKnowledgeService.class, CALLS_REAL_METHODS);
    MemoryDao memories = mock(MemoryDao.class);
    PgVectorStore store = mock(PgVectorStore.class);
    EvidenceDao evidenceDao = mock(EvidenceDao.class);
    ReflectionTestUtils.setField(service, "memoryDao", memories);
    ReflectionTestUtils.setField(service, "memory", store);
    ReflectionTestUtils.setField(service, "evidenceDao", evidenceDao);
    ReflectionTestUtils.setField(service, "json", new ObjectMapper());
    doNothing().when(service).requireAccess("owner", "viewer", 4);
    when(memories.selectAllActiveArchivedMessageIds("owner")).thenReturn(List.of("1"));
    List<Document> documents = new ArrayList<>();
    for (int id = 24; id >= 1; id--) {
      documents.add(Document.builder().id(String.valueOf(id)).text("test").score(0.5).build());
    }
    when(store.similaritySearch(any(SearchRequest.class))).thenReturn(documents);
    SearchPlan plan = SearchPlan.prepareForViewer(mock(Ai.class), new AiSchemas(), "유품", Map.of(), () -> false);
    KnowledgeToolSession session = new KnowledgeToolSession(() -> plan);
    // 원문이 삭제됐거나 허용되지 않은 후보는 반환하지 않아도 다음 페이지로 진행한다.
    assertEquals(List.of(), service.searchVerifiedArchivedMemories("owner", "viewer", "유품", 4, session, ""));
    String second = session.archiveNextCursor();
    assertTrue(!second.isBlank());
    verify(evidenceDao).selectOwnerMemory(1L, "owner");
    verify(evidenceDao).selectOwnerMemory(8L, "owner");
    service.searchVerifiedArchivedMemories("owner", "viewer", "유품", 4, session, second);
    String third = session.archiveNextCursor();
    verify(evidenceDao).selectOwnerMemory(9L, "owner");
    service.searchVerifiedArchivedMemories("owner", "viewer", "유품", 4, session, third);
    verify(evidenceDao).selectOwnerMemory(24L, "owner");
    assertEquals("", session.archiveNextCursor());
    verify(store, times(1)).similaritySearch(any(SearchRequest.class));
    verify(service, times(3)).requireAccess("owner", "viewer", 4);

    assertThrows(ApiException.class, () -> service.searchVerifiedArchivedMemories("owner", "viewer", "장례", 4, session, second));
    assertThrows(ApiException.class, () -> service.searchVerifiedArchivedMemories("owner", "viewer", "장례", 4, session, "invented"));
  }

  @Test
  void completeViewerQuestionIsResolvedInOneGenerationAndThenFixed() {
    Ai model = mock(Ai.class);
    Ai.Result generated = new Ai.Result();
    generated.setData(Map.of("resolved", true, "query", "박서연은 장례 방식과 유품, 계정 처리를 어떻게 정했는가?",
        "referenceIds", List.of("member-information"), "clarifyQuestion", ""));
    when(model.structured(any(), any(), any(), any())).thenReturn(generated);
    SearchPlan plan = SearchPlan.prepareForViewer(model, new AiSchemas(),
        "엄마는 장례 방식과 유품, 계정 처리를 어떻게 정했어?",
        Map.of("memberInformation", Map.of("basicFacts", Map.of("name", "박서연"))), () -> false);
    assertEquals("박서연은 장례 방식과 유품, 계정 처리를 어떻게 정했는가?", plan.query());
    assertEquals(plan.query(), plan.bind("searchOwnerRecords", Map.of("query", "임의 검색어")).get("query"));
    assertEquals(plan.query(), plan.bind("searchLongTermMemory", Map.of()).get("query"));
    verify(model, times(1)).structured(any(), any(), any(), any());
    KnowledgeToolSession session = new KnowledgeToolSession(() -> plan);
    assertEquals("first", session.invoke("searchOwnerRecords", "{}", () -> "first"));
    assertEquals("first", session.invoke("searchOwnerRecords", "{}", () -> "wrong"));
  }

  @Test
  void unresolvedViewerPronounAsksBackInsteadOfSearching() {
    Ai model = mock(Ai.class);
    Ai.Result generated = new Ai.Result();
    generated.setData(Map.of("resolved", false, "query", "", "referenceIds", List.of(),
        "clarifyQuestion", "누구를 말하는 거야?"));
    when(model.structured(any(), any(), any(), any())).thenReturn(generated);
    SearchPlan plan = SearchPlan.prepareForViewer(model, new AiSchemas(), "그 사람은?", Map.of(), () -> false);
    assertTrue(plan.askBack());
    assertTrue(plan.needsClarification());
    verify(model, times(1)).structured(any(), any(), any(), any());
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
