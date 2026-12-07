package com.example.everme.clone.service;

import com.example.everme.access.service.AccessHistoryService;
import com.example.everme.access.service.ConversationAccessService;
import com.example.everme.conversation.service.CloneConversationService;
import com.example.everme.conversation.service.ContextService;
import com.example.everme.conversation.service.ConversationKnowledgeService;
import com.example.everme.conversation.service.OwnerAudioService;
import com.example.everme.member.service.MemberDataService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.conversation.support.CloneTools;
import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.clone.controller.AnalysisController;
import com.example.everme.conversation.controller.ViewerConversationController;
import com.example.everme.conversation.dao.ContextDao;
import com.example.everme.conversation.dao.ConversationSearchDao;
import com.example.everme.conversation.dao.EvidenceDao;
import com.example.everme.conversation.dao.MessageDao;
import com.example.everme.clone.dao.ProfileDao;
import com.example.everme.conversation.dao.SessionDao;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.exception.ApiErrorHandler;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.support.AnalysisSegment;
import com.example.everme.clone.support.Catalog;
import com.example.everme.conversation.support.ConversationTitles;
import com.example.everme.conversation.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class AssessmentThresholdTests {
  @Test
  void titleGenerationSharesFirstThreePairsAndKeepsCallerPrompt() {
    Ai model = mock(Ai.class);
    var titles = new ConversationTitles(model, new AiSchemas());
    when(model.structured(eq("summary"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("topic", "  shared title  "), "fake", 0, 0, 0, 0, 0));
    List<Map<String, Object>> stored = List.of(Map.of("user_text", "first", "assistant_text", "reply1"),
        Map.of("user_text", "second", "assistant_text", "reply2"));
    assertEquals("shared title", titles.generateTitle("owner prompt", stored,
        List.of(Map.of("user", "third", "assistant", "reply3"), Map.of("user", "fourth", "assistant", "reply4"))));
    List<Map<String, Object>> viewer = new ArrayList<>(stored);
    viewer.add(Map.of("user_text", "third", "assistant_text", "reply3"));
    assertEquals("shared title", titles.generateTitle("viewer prompt", viewer, List.of()));
    for (String prompt : List.of("owner prompt", "viewer prompt")) {
      verify(model).structured(eq("summary"), eq(prompt), eq(Map.of("turns", List.of(
          Map.of("user", "first", "assistant", "reply1"), Map.of("user", "second", "assistant", "reply2"),
          Map.of("user", "third", "assistant", "reply3")))), anyMap());
    }
  }

  @Test
  void bothSearchRoutesNormalizeAndEscapeIdenticalKeywords() {
    var knowledge = mock(ConversationSearchDao.class);
    var evidence = mock(EvidenceDao.class);
    var turns = mock(MessageDao.class);
    var access = mock(ConversationAccessService.class);
    var model = mock(Ai.class);
    when(access.requireCloneAccess("owner", "viewer")).thenReturn(2);
    when(model.embed(anyList())).thenReturn(List.of(new float[] {1}));
    when(turns.selectAllRecentOwnerMessages("owner")).thenReturn(List.of(Map.of("id", 1L)));
    var retrieval = new ConversationKnowledgeService(null, null, null, turns, null, model, knowledge,
        new ObjectMapper(), new AiSchemas(), null, access, evidence);
    List<String> keywords = java.util.Arrays.asList(null, " a ", " alpha ", "alpha", "%_", "x\\y", "x".repeat(21), "four", "five", "six");
    List<String> patterns = List.of("alpha", "\\%\\_", "x\\\\y", "four", "five");
    try {
      retrieval.searchRecords("owner", "viewer", null, 2, "query", keywords, true, 0);
      retrieval.searchOwnerMessagesByKeywords("owner", "query", keywords, 2, 5);
      verify(knowledge).selectAllSearchResults(eq("owner"), isNull(), isNull(), eq(2), eq(true), anyString(), eq(patterns), eq(0));
      verify(evidence).selectAllKeywordOwnerRecords(eq("owner"), eq(List.of(1L)), eq(patterns), eq(2), anyString(), eq(5));
    } finally {
      retrieval.close();
    }
  }
  @Nested
  class ViewerRecords {
    private final SessionDao sessions = mock(SessionDao.class);
    private final MessageDao turns = mock(MessageDao.class);
    private final MemberDataService records = mock(MemberDataService.class);
    private final ContextService contexts = mock(ContextService.class);
    private final TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final CloneConversationService clone = new CloneConversationService(sessions, turns, records,
        new ObjectMapper(), tx, contexts, mock(MessageWriter.class),
        mock(Ai.class), mock(ConversationTitles.class), mock(Catalog.class), new AiSchemas(),
        mock(ConversationKnowledgeService.class), mock(CloneTools.class), mock(EvidenceDao.class));

    @Test
    void deletionInvalidatesSummaryAndAdvancesVersionBeforeEmptySessionCheck() {
      when(sessions.selectSessionForUpdate(1L)).thenReturn(Map.of("owner_email", "owner", "viewer_email", "viewer",
          "conversation_type", "viewer", "analysis", "{\"version\":3}"));
      when(turns.deleteViewerMessage("owner", "viewer", 1L, 7L)).thenReturn(1);
      when(sessions.deleteEmptyViewerSession("owner", "viewer", 1L)).thenReturn(1);
      assertTrue(clone.deactivateMessage("owner", "viewer", 1L, 7L));
      var order = inOrder(records, sessions, turns, contexts);
      order.verify(records).lockMember("owner");
      order.verify(sessions).selectSessionForUpdate(1L);
      order.verify(turns).deleteViewerMessage("owner", "viewer", 1L, 7L);
      order.verify(sessions).updateSessionAnalysis(1L, "{\"version\":4}");
      order.verify(contexts).deactivateMessage(7L);
      order.verify(contexts).invalidateSummaries(1L);
      order.verify(sessions).deleteEmptyViewerSession("owner", "viewer", 1L);
      order.verify(contexts).deactivateSession(1L);
    }

    @Test
    void rejectsOtherParticipantsAndWrongMessagesBeforeInvalidatingContext() {
      when(sessions.selectSessionForUpdate(1L)).thenReturn(Map.of("owner_email", "owner", "viewer_email", "other", "conversation_type", "viewer"));
      assertEquals(404, assertThrows(ApiException.class,
          () -> clone.deactivateMessage("owner", "viewer", 1L, 7L)).status());
      verifyNoInteractions(turns, contexts);
      when(sessions.selectSessionForUpdate(1L)).thenReturn(Map.of("owner_email", "owner", "viewer_email", "viewer", "conversation_type", "viewer"));
      assertEquals(404, assertThrows(ApiException.class,
          () -> clone.deactivateMessage("owner", "viewer", 1L, 99L)).status());
      verifyNoInteractions(contexts);
    }

    @Test
    void savedAnswerChecksSessionMessageAndSavedAccessLevel() {
      when(turns.selectAllViewerMessages("owner", "viewer", 1L)).thenReturn(List.of(Map.of("id", 7L,
          "metadata", "{\"response\":{\"accessLevel\":3,\"answer\":\"saved\"}}")));
      assertEquals(403, assertThrows(ApiException.class,
          () -> clone.getAssistantText("owner", "viewer", 1L, 7L, 2)).status());
      assertEquals("saved", clone.getAssistantText("owner", "viewer", 1L, 7L, 3));
      assertEquals(404, assertThrows(ApiException.class,
          () -> clone.getAssistantText("owner", "viewer", 1L, 99L, 4)).status());
    }
  }

  @Nested
  class ContextSnapshots {
    private final SessionDao sessions = mock(SessionDao.class);
    private final MessageDao turns = mock(MessageDao.class);
    private final ContextDao contextDao = mock(ContextDao.class);
    private final Ai model = mock(Ai.class);
    private final ContextService contexts = new ContextService(sessions, turns, contextDao, mock(MemberDataService.class),
        mock(ChatMemory.class), model, new AiSchemas(), new ObjectMapper(),
        new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @ParameterizedTest
    @ValueSource(ints = {19, 20, 39, 40, 60})
    void retainsTwentyRecentPairsAndSummarizesOnlyCompletedOlderBlocks(int count) {
      when(sessions.selectSessionForUpdate(1L)).thenReturn(Map.of("conversation_type", "viewer", "analysis", "{\"version\":1}"));
      when(sessions.selectSessionOwner(1L)).thenReturn("owner");
      List<Map<String, Object>> pairs = new ArrayList<>();
      for (long id = 1; id <= count; id++) pairs.add(Map.of("id", id, "user_text", "question", "assistant_text", "answer"));
      when(turns.selectAllSessionPairs(1L)).thenReturn(pairs);
      when(model.structured(eq("summary"), anyString(), anyMap(), anyMap()))
          .thenReturn(new Ai.Result(Map.of("summary", "summary"), "fake", 0, 0, 0, 0, 0));
      contexts.synchronizeConversationContext(1L);
      int blocks = Math.max(0, (count - 20) / 20);
      verify(model, times(blocks)).structured(eq("summary"), anyString(), argThat(input -> ((List<?>) input.get("turns")).size() == 20), anyMap());
      verify(contextDao, times(blocks)).insertContextSummary(eq(1L), anyInt(), anyLong(), anyLong(), eq("summary"));
    }

    @Test
    void rejectsSummaryWhenVersionChangedDuringModelCallEvenWithSamePairCount() {
      Map<String, Object> before = Map.of("conversation_type", "viewer", "analysis", "{\"version\":1}");
      Map<String, Object> after = Map.of("conversation_type", "viewer", "analysis", "{\"version\":2}");
      when(sessions.selectSessionForUpdate(1L)).thenReturn(before);
      when(sessions.selectSessionOwner(1L)).thenReturn("owner");
      List<Map<String, Object>> pairs = new ArrayList<>();
      for (long id = 1; id <= 40; id++) pairs.add(Map.of("id", id, "user_text", "question", "assistant_text", "answer"));
      when(turns.selectAllSessionPairs(1L)).thenReturn(pairs);
      when(model.structured(eq("summary"), anyString(), anyMap(), anyMap())).thenAnswer(call -> {
        when(sessions.selectSessionForUpdate(1L)).thenReturn(after);
        return new Ai.Result(Map.of("summary", "stale"), "fake", 0, 0, 0, 0, 0);
      });
      assertEquals(409, assertThrows(ApiException.class, () -> contexts.synchronizeConversationContext(1L)).status());
      verify(contextDao, never()).insertContextSummary(anyLong(), anyInt(), anyLong(), anyLong(), anyString());
    }
  }
  @Nested
  class ViewerApi {
    private final ApiMemberContext members = mock(ApiMemberContext.class);
    private final CloneConversationService conversations = mock(CloneConversationService.class);
    private final ConversationAccessService access = mock(ConversationAccessService.class);
    private final OwnerAudioService audio = mock(OwnerAudioService.class);
    private final AccessHistoryService history = mock(AccessHistoryService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
      when(members.requireAuthenticatedEmail("Bearer viewer")).thenReturn("viewer");
      when(members.requireAuthenticatedEmail(null)).thenThrow(new ApiException(401, "login"));
      when(access.requireParticipantConversationOwner("viewer", 1L)).thenReturn("owner");
      when(access.requireParticipantConversationOwner("viewer", 2L)).thenThrow(new ApiException(404, "missing"));
      when(access.requireCloneAccess("owner", "viewer")).thenReturn(2);
      mvc = MockMvcBuilders.standaloneSetup(
          new ViewerConversationController(members, conversations, access, audio, history))
          .setControllerAdvice(new ApiErrorHandler()).build();
    }

    @Test
    void titleAndDeletesManageOwnRecordsWithoutActiveGrant() throws Exception {
      mvc.perform(MockMvcRequestBuilders.patch("/api/viewer/1")
          .header("Authorization", "Bearer viewer").contentType("application/json").content("{\"title\":\"my title\"}"))
          .andExpect(MockMvcResultMatchers.status().isNoContent());
      verify(conversations).rename(eq("owner"), eq("viewer"), argThat(s -> s.getSessionId() == 1L && s.getTopic().equals("my title")));
      mvc.perform(MockMvcRequestBuilders.delete("/api/viewer/1")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.status().isNoContent());
      when(conversations.deactivateMessage("owner", "viewer", 1L, 7L)).thenReturn(true);
      mvc.perform(MockMvcRequestBuilders.delete("/api/viewer/1/messages/7")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.jsonPath("$.conversationDeleted").value(true));
      verify(access, never()).requireCloneAccess(anyString(), anyString());
    }

    @Test
    void validatesAuthenticationOwnershipAndTitle() throws Exception {
      mvc.perform(MockMvcRequestBuilders.delete("/api/viewer/1"))
          .andExpect(MockMvcResultMatchers.status().isUnauthorized());
      mvc.perform(MockMvcRequestBuilders.delete("/api/viewer/2")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.status().isNotFound());
      for (String title : List.of(" ", "x".repeat(1001))) {
        mvc.perform(MockMvcRequestBuilders.patch("/api/viewer/1")
            .header("Authorization", "Bearer viewer").contentType("application/json")
            .content(new ObjectMapper().writeValueAsString(Map.of("title", title))))
            .andExpect(MockMvcResultMatchers.status().isBadRequest());
      }
      verifyNoInteractions(conversations);
    }

    @Test
    void summaryPreservesExistingContentAfterGrantDowngradeOrRevocation() throws Exception {
      when(conversations.prepareConversationContext("owner", "viewer", 1L)).thenReturn(Map.of("sessionId", "1",
          "summaries", List.of(Map.of("summary", "previously shared")), "recent", List.of()));
      mvc.perform(MockMvcRequestBuilders.get("/api/viewer/1/context")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.jsonPath("$.summaries[0].summary").value("previously shared"));
      verify(access, never()).requireCloneAccess(anyString(), anyString());
    }

    @Test
    void savedAnswerEventsKeepOwnerWireFormatAndRejectRestrictedAnswers() throws Exception {
      when(conversations.getAssistantText("owner", "viewer", 1L, 7L, 2)).thenReturn("saved answer");
      var pending = mvc.perform(MockMvcRequestBuilders.get("/api/viewer/1/messages/7/events")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.request().asyncStarted()).andReturn();
      var completed = mvc.perform(MockMvcRequestBuilders.asyncDispatch(pending))
          .andExpect(MockMvcResultMatchers.status().isOk()).andReturn();
      String body = completed.getResponse().getContentAsString();
      assertTrue(body.contains("event:delta"));
      assertTrue(body.contains("saved answer"));
      assertTrue(body.contains("event:done"));
      when(conversations.getAssistantText("owner", "viewer", 1L, 7L, 2))
          .thenThrow(new ApiException(403, "restricted"));
      mvc.perform(MockMvcRequestBuilders.get("/api/viewer/1/messages/7/events")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.status().isForbidden());
      verify(history).recordDeniedAccess("owner", "viewer", 1L, AccessHistoryService.MESSAGE_READ, AccessHistoryService.LEVEL_EXCEEDED, 2);
    }

    @Test
    void speechUploadsReuseAudioServiceAndCheckCurrentGrant() throws Exception {
      var file = new MockMultipartFile("file", "voice.wav", "audio/wav", new byte[] {1});
      when(audio.transcribeAudio(any())).thenReturn("transcript");
      mvc.perform(MockMvcRequestBuilders.multipart("/api/viewer/1/speech")
          .file(file).header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.jsonPath("$.text").value("transcript"));
      mvc.perform(MockMvcRequestBuilders.multipart("/api/viewer/1/speech")
          .header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.status().isBadRequest());
      when(access.requireCloneAccess("owner", "viewer")).thenThrow(new ResponseStatusException(
          HttpStatus.FORBIDDEN, "revoked"));
      mvc.perform(MockMvcRequestBuilders.multipart("/api/viewer/1/speech")
          .file(file).header("Authorization", "Bearer viewer"))
          .andExpect(MockMvcResultMatchers.status().isForbidden());
      verify(audio, times(1)).transcribeAudio(any());
    }
  }
  private final AnalysisService analysis = mock(AnalysisService.class);
  private final ProfileDao profiles = mock(ProfileDao.class);
  private final MessageDao messages = mock(MessageDao.class);
  private final Ai ai = mock(Ai.class);
  private final Catalog catalog = mock(Catalog.class);
  private final AssessmentService service = new AssessmentService(analysis, profiles, messages,
      mock(MemberDataService.class), mock(TransactionTemplate.class), ai, mock(AiSchemas.class), catalog);

  @Test
  void manualRefreshRegistersPersistentWorkWithoutRunningModels() {
    ApiMemberContext members = mock(ApiMemberContext.class);
    when(members.requireAuthenticatedEmail("Bearer test")).thenReturn("owner");
    AnalysisService analysis = mock(AnalysisService.class);
    AssessmentService assessments = mock(AssessmentService.class);
    AnalysisJobService jobs = mock(AnalysisJobService.class);
    when(jobs.registerJob("owner", false)).thenReturn(java.util.Map.of("jobId", "1", "status", "running"));
    AnalysisController controller = new AnalysisController(members, analysis, jobs);
    var response = controller.registerAnalysisJob("Bearer test");
    assertEquals(202, response.getStatusCode().value());
    assertEquals("1", response.getBody().get("jobId"));
    verify(jobs).registerJob("owner", false);
    verifyNoInteractions(analysis, assessments);
  }

  @Test
  void assessmentBoundariesIncludeRemainderAndCrossSessionPairs() {
    for (int[] example : new int[][] {{0,14,0},{0,20,1},{0,54,1},{0,111,1},{0,128,2},{0,154,2},{7,13,1},{7,33,1},{11,89,1},{11,109,2}}) {
      java.util.List<AnalysisSegment> input = new java.util.ArrayList<>();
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

  private AnalysisSegment segment(Long session, int count) {
    java.util.List<java.util.Map<String,Object>> turns = new java.util.ArrayList<>();
    java.util.List<Object> sources = new java.util.ArrayList<>();
    java.util.Set<String> ids = new java.util.HashSet<>();
    for (int i = 0; i < count; i++) {
      String id = session + ":" + i;
      turns.add(java.util.Map.of("id", id, "user_text", "text " + id));
      sources.add(java.util.Map.of("id", id, "text", "text " + id));
      ids.add(id);
    }
    return new AnalysisSegment(session, 0, count, turns, ids, sources);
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
    assertEquals(19, service.countNewPairs(ids, latest));
    ids.add("23");
    assertEquals(20, service.countNewPairs(ids, latest));
    ids.remove("1");
    assertEquals(20, service.countNewPairs(ids, latest));
  }

  @Test
  void legacyAssessmentDoesNotTreatOldEvidenceAsNew() {
    CloneAssessments latest = new CloneAssessments();
    latest.setInputSnapshot(Map.of("sources", List.of(Map.of("id", "99"))));
    assertEquals(1, service.countNewPairs(Set.of("1", "2", "99", "100"), latest));
  }

  private void setup(int count) {
    when(analysis.prepareProfileSnapshot("owner")).thenReturn(Map.of("version", 1L, "elements", Map.of()));
    List<Map<String, Object>> rows = new ArrayList<>();
    for (int i = 1; i <= count; i++) rows.add(Map.of("id", Integer.toString(i)));
    when(messages.selectAllSavedSources("owner")).thenReturn(rows);
    when(ai.models()).thenReturn(Map.of());
    when(catalog.getElementCodes()).thenReturn(Set.of());
    when(catalog.buildAnalysisDocument()).thenReturn(Map.of());
  }
}
