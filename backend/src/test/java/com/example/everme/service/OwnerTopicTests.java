package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class OwnerTopicTests {
  @ParameterizedTest
  @CsvSource({"1, provisional", "2, provisional", "3, provisional", "2, manual", "2, auto"})
  @SuppressWarnings("unchecked")
  void thirdPairFinalizesOnlyProvisionalTitles(int previousCount, String source) throws Exception {
    ObjectMapper json = new ObjectMapper();
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    MemberDataService records = mock(MemberDataService.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    Ai ai = mock(Ai.class);
    String analysis = json.writeValueAsString(Map.of("turnCount", previousCount, "topicSource", source));
    Map<String, Object> row = Map.of("id", 42L, "topic", "처음 나눈 이야기", "stored_topic", "처음 나눈 이야기",
        "analysis", analysis, "turn_count", previousCount, "status", "generated");
    when(records.requireMember("owner")).thenReturn(Map.of("email", "owner"));
    when(records.lockMember("owner")).thenReturn(Map.of("email", "owner"));
    when(records.requireBatch("owner", 42L)).thenReturn(row);
    List<Map<String, Object>> previous = new ArrayList<>();
    for (long i = 1; i <= previousCount; i++) previous.add(Map.of("id", i, "user_text", "등산 이야기 " + i,
        "assistant_text", "이전 답변"));
    when(messages.selectAllSessionMessages(42L)).thenReturn(previous);
    ContextService contexts = mock(ContextService.class);
    when(contexts.prepare(42L)).thenReturn(Map.of());
    when(ai.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap())).thenReturn(new Ai.Result(
        Map.of("assistant", "응답", "userMessageClassification", Map.of("level", "L1", "reason", "일상 이야기")),
        "mock", 0, 0, 0));
    when(ai.structured(eq("summary"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("topic", "산에서 보낸 하루"), "mock", 0, 0, 0));
    doAnswer(call -> {
      ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    OwnerConversationService service = new OwnerConversationService(sessions, messages,
        records, json, tx, Catalog.load(json), new AiSchemas(), ai, mock(MessageWriter.class), contexts,
        mock(MemoryService.class), mock(com.example.everme.dao.ProfileDao.class));

    service.message("owner", 42L, null, "오늘도 등산했어");

    boolean finalized = "provisional".equals(source) && previousCount + 1 >= 3;
    if (finalized) {
      verify(sessions).updateSessionTopic(42L, "산에서 보낸 하루");
      org.mockito.ArgumentCaptor<Map<String, Object>> input = org.mockito.ArgumentCaptor.forClass(Map.class);
      verify(ai).structured(eq("summary"), eq(com.example.everme.prompt.Prompts.OWNER_CHAT_TITLE), input.capture(), anyMap());
      assertEquals(3, ((List<?>) input.getValue().get("turns")).size());
    } else {
      verify(sessions, never()).updateSessionTopic(anyLong(), anyString());
      verify(ai, never()).structured(eq("summary"), anyString(), anyMap(), anyMap());
    }
    org.mockito.ArgumentCaptor<String> saved = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(sessions, atLeastOnce()).updateSessionAnalysis(eq(42L), saved.capture());
    Map<String, Object> counted = json.readValue(saved.getValue(), Map.class);
    assertEquals(finalized ? "auto" : source, counted.get("topicSource"));
  }
}
