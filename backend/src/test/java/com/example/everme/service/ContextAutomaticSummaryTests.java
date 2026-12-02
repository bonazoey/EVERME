package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.ContextDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dao.SessionDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class ContextAutomaticSummaryTests {
  @Test
  void correctionUsesOnlyTurnsBeforeTheEditedMessage() {
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    ContextDao contexts = mock(ContextDao.class);
    when(messages.selectAllSessionPairs(42L)).thenReturn(List.of(
        Map.of("id", 1L, "user_text", "앞선 발언", "assistant_text", "앞선 답변"),
        Map.of("id", 2L, "user_text", "수정 전 발언", "assistant_text", "수정 전 답변"),
        Map.of("id", 3L, "user_text", "이후 발언", "assistant_text", "이후 답변")));
    ContextService service = new ContextService(sessions, messages, contexts, mock(RunDao.class),
        mock(MemberDataService.class), mock(ChatMemory.class), mock(Ai.class), new AiSchemas(),
        new ObjectMapper(), mock(TransactionTemplate.class));
    Map<String, Object> input = service.prepareBefore(42L, 2L);
    assertEquals(List.of(Map.of("role", "user", "content", "앞선 발언"),
        Map.of("role", "assistant", "content", "앞선 답변")), input.get("recent"));
    assertEquals(List.of(), input.get("summaries"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void recordedAutomaticallySummarizesTheFirst20After40Pairs() {
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    ContextDao contexts = mock(ContextDao.class);
    RunDao runs = mock(RunDao.class);
    MemberDataService members = mock(MemberDataService.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    Ai ai = mock(Ai.class);
    doAnswer(call -> {
      ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    List<Map<String, Object>> pairs = LongStream.rangeClosed(1, 40)
        .mapToObj(id -> Map.<String, Object>of("id", id, "user_text", "user " + id,
            "assistant_text", "reply " + id)).toList();
    when(messages.selectAllSessionPairs(42L)).thenReturn(pairs);
    when(sessions.selectSessionOwner(42L)).thenReturn("owner");
    when(ai.structured(eq("summary"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("summary", "이전 대화 요약"), "mock", 0, 0, 0));
    ContextService service = new ContextService(sessions, messages, contexts, runs, members,
        mock(ChatMemory.class), ai, new AiSchemas(), new ObjectMapper(), tx);

    service.recorded(42L);

    verify(contexts).insertContextSummary(42L, 1, 1L, 20L, "이전 대화 요약");
    verify(contexts).deleteOldContextSummaries(42L);
  }
}
