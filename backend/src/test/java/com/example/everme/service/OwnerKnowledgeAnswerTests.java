package com.example.everme.service;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.ai.CloneTools;
import com.example.everme.common.JsonUtils;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerKnowledgeAnswerTests {
  private final ObjectMapper json = new ObjectMapper();
  private final Ai ai = mock(Ai.class);
  private final ConversationKnowledgeService knowledge = mock(ConversationKnowledgeService.class);
  private final MessageWriter writer = mock(MessageWriter.class);
  private final TransactionTemplate tx = mock(TransactionTemplate.class);
  private final MessageDao messageDao = mock(MessageDao.class);
  private OwnerConversationService service;

  @BeforeEach
  void setup() {
    AiSchemas schemas = new AiSchemas();
    Catalog catalog = mock(Catalog.class);
    CloneTools tools = new CloneTools(mock(AnalysisService.class), catalog, schemas, knowledge);
    service = new OwnerConversationService(mock(SessionDao.class), messageDao, mock(MemberDataService.class), json,
        tx, catalog, schemas, ai, writer, mock(ContextService.class), knowledge, mock(ProfileDao.class), tools);
    when(knowledge.enabled()).thenReturn(true);
    when(ai.models()).thenReturn(Map.of("answer", "test"));
    when(knowledge.searchRecords(eq("owner"), eq("owner"), isNull(), eq(4), anyString(), anyList(), eq(false), eq(0)))
        .thenReturn(List.of(Map.of("id", "knowledge:514", "session_id", 184L, "content", "장송의 프리렌을 좋아한다", "kind", "CONTEXTUAL",
            "sources", "[{\"message_id\":\"929\"},{\"message_id\":\"930\"}]", "similarity", 0.7)));
    when(knowledge.readConversation("owner", "owner", false, 4, 929L, 0, 1))
        .thenReturn(List.of(Map.of("id", "929", "messageId", "929", "sessionId", "184", "content", "장송의 프리렌", "assistantText", "어떤 점이 좋아?"),
            Map.of("id", "930", "messageId", "930", "sessionId", "184", "content", "힘멜의 순애")));
  }

  @Test
  void searchThenReadThenFinalAnswerNeedsOnlyThreeCalls() {
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenReturn(search(), read(), answer(List.of("929", "930")));
    Ai.Result result = reply(null, false);
    assertEquals("장송의 프리렌! 힘멜의 순애가 좋다고 했어.", result.data().get("assistant"));
    assertFalse(result.data().containsKey("selectedMessageIds"));
    assertEquals(30, result.inputTokens());
    verify(ai, times(3)).respond(anyString(), anyList(), anyMap(), anyList());
    verify(ai, never()).structured(anyString(), anyString(), anyMap(), anyMap());
    verify(knowledge).readConversation("owner", "owner", false, 4, 929L, 0, 1);
  }

  @Test
  void streamingForwardsOnlyAssistantTextAndUsesSameTools() {
    List<Map<String, Object>> responses = List.of(search(), read(), answer(List.of("929", "930")));
    AtomicInteger calls = new AtomicInteger();
    when(ai.streamRespond(anyString(), anyList(), anyMap(), anyList(), any(), any())).thenAnswer(invocation -> {
      Map<String, Object> response = responses.get(calls.getAndIncrement());
      if (calls.get() == 3) {
        Consumer<String> delta = invocation.getArgument(4);
        String text = JsonUtils.text(JsonUtils.path(JsonUtils.list(JsonUtils.path(JsonUtils.list(response.get("output")).getFirst(), "content")).getFirst(), "text"));
        for (int i = 0; i < text.length(); i++) delta.accept(text.substring(i, i + 1));
      }
      return response;
    });
    StringBuilder streamed = new StringBuilder();
    Ai.Result result = reply(streamed::append, false);
    assertEquals(result.data().get("assistant"), streamed.toString());
    assertEquals(3, calls.get());
    verify(ai, never()).respond(anyString(), anyList(), anyMap(), anyList());
  }

  @Test
  void unverifiedContextualOrInventedSourcesFailBeforeStorage() {
    for (String invalid : List.of("knowledge:514", "999")) {
      when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenReturn(search(), answer(List.of(invalid)));
      assertThrows(RuntimeException.class, () -> service.message("owner", null, "test", "애니 취향", null, () -> false));
    }
    verifyNoInteractions(tx, writer);
  }

  @Test
  void correctionExcludesCurrentSessionFromModelAndEvidence() {
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenReturn(search(), answer(List.of()));
    reply(null, true);
    ArgumentCaptor<List<Object>> inputs = ArgumentCaptor.forClass(List.class);
    verify(ai, times(2)).respond(anyString(), inputs.capture(), anyMap(), anyList());
    assertFalse(JsonUtils.write(json, inputs.getAllValues().get(1)).contains("knowledge:514"));
  }

  @Test
  void exhaustedToolBudgetStillAllowsFinalAnswerWithoutTools() {
    List<Map<String, Object>> responses = new ArrayList<>();
    for (int i = 0; i < 6; i++) responses.add(search());
    responses.add(answer(List.of()));
    AtomicInteger calls = new AtomicInteger();
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenAnswer(invocation -> {
      int call = calls.getAndIncrement();
      if (call == 6) assertTrue(((List<?>) invocation.getArgument(3)).isEmpty());
      return responses.get(call);
    });
    assertNotNull(reply(null, false));
    assertEquals(7, calls.get());
  }

  @Test
  void cancellationAndMalformedOrIncompleteAnswerNeverStore() {
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenThrow(new CancellationException());
    assertThrows(CancellationException.class, () -> service.message("owner", null, "test", "사과", null, () -> false));
    doReturn(Map.of("status", "incomplete")).when(ai).respond(anyString(), anyList(), anyMap(), anyList());
    assertThrows(RuntimeException.class, () -> service.message("owner", null, "test", "사과", null, () -> false));
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenReturn(completed(List.of(Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", "{\"assistant\":\"a\",\"assistant\":\"b\"}"))))));
    assertThrows(RuntimeException.class, () -> service.message("owner", null, "test", "사과", null, () -> false));
    verifyNoInteractions(tx, writer);
  }

  @Test
  void disabledFlagUsesLegacyGenerationContract() {
    ReflectionTestUtils.setField(service, "ownerUnifiedEnabled", false);
    when(ai.respond(anyString(), anyList(), anyMap(), anyList())).thenReturn(completed(List.of()));
    when(ai.structured(anyString(), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("assistant", "응"), "test", 0, 0, 0, 0, 0));
    assertEquals("응", reply(null, false).data().get("assistant"));
    verify(ai).structured(eq("answer"), anyString(), anyMap(), anyMap());
  }

  private Ai.Result reply(Consumer<String> delta, boolean exclude) {
    return ReflectionTestUtils.invokeMethod(service, "ownerReply", "owner", exclude ? 184L : null,
        new java.util.LinkedHashMap<>(Map.of("content", "내가 좋아하는 애니는?")), "답변 규칙", delta,
        (java.util.function.BooleanSupplier) () -> false, exclude);
  }

  private Map<String, Object> search() { return call("searchOwnerRecords", "{\"query\":\"애니\",\"keywords\":[],\"scope\":\"ALL\",\"cursor\":\"\"}"); }
  private Map<String, Object> read() { return call("readConversation", "{\"messageId\":\"929\",\"beforePairs\":0,\"afterPairs\":1}"); }
  private Map<String, Object> call(String name, String args) {
    return completed(List.of(Map.of("type", "function_call", "name", name, "call_id", "call_" + name, "arguments", args)));
  }
  private Map<String, Object> answer(List<String> ids) {
    String text = JsonUtils.write(json, Map.of("assistant", "장송의 프리렌! 힘멜의 순애가 좋다고 했어.", "requestedMemory", "",
        "userMessageClassification", Map.of("level", "L1", "reason", "취향"), "selectedMessageIds", ids));
    return completed(List.of(Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", text)))));
  }
  private Map<String, Object> completed(Object outputs) {
    return Map.of("status", "completed", "output", outputs, "usage", Map.of("input_tokens", 10, "output_tokens", 2));
  }
}
