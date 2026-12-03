package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.RunDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.example.everme.prompt.Prompts;
import com.example.everme.common.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerMessageClassificationTests {
  @Test
  @SuppressWarnings("unchecked")
  void existingConversationPassesItsContextToStreamingReply() throws Exception {
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    MemberDataService records = mock(MemberDataService.class);
    ContextService contexts = mock(ContextService.class);
    MemoryService memory = mock(MemoryService.class);
    Ai ai = mock(Ai.class);
    when(records.requireMember("owner")).thenReturn(Map.of("email", "owner"));
    when(records.requireBatch("owner", 42L)).thenReturn(Map.of("topic", "취미"));
    when(messages.selectAllSessionMessages(42L)).thenReturn(List.of(Map.of("user_text", "나는 등산을 좋아해", "assistant_text", "좋네요")));
    Map<String, Object> previous = Map.of("role", "USER", "content", "나는 등산을 좋아해");
    Map<String, Object> summary = Map.of("summary", "예전에 산을 자주 찾았다");
    when(contexts.prepare(42L)).thenReturn(Map.of("recent", List.of(previous), "summaries", List.of(summary)));
    when(memory.ownerRelated("owner", 42L, "내가 좋아하는 게 뭐였지?"))
        .thenReturn(List.of("나는 등산을 좋아해"));
    when(ai.streamStructured(eq("answer"), anyString(), anyMap(), anyMap(), any()))
        .thenThrow(new IllegalStateException("captured"));
    OwnerConversationService service = new OwnerConversationService(sessions, messages, mock(RunDao.class), records,
        new ObjectMapper(), mock(TransactionTemplate.class), Catalog.load(new ObjectMapper()),
        new AiSchemas(), ai, mock(MessageWriter.class), contexts, memory, mock(com.example.everme.dao.ProfileDao.class));

    assertThrows(IllegalStateException.class,
        () -> service.message("owner", 42L, "", "내가 좋아하는 게 뭐였지?", delta -> {}, () -> false));
    ArgumentCaptor<Map> input = ArgumentCaptor.forClass(Map.class);
    ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
    verify(ai).streamStructured(eq("answer"), instructions.capture(), input.capture(), anyMap(), any());
    assertEquals(List.of(previous), input.getValue().get("recent"));
    assertEquals(List.of(summary), input.getValue().get("summaries"));
    assertEquals(List.of("나는 등산을 좋아해"), input.getValue().get("pastUserStatements"));
    assertTrue(instructions.getValue().contains("아까 말한 것"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void newConversationReceivesPreviousStatementsAndSearchFailureDoesNotBlockReply() throws Exception {
    MemberDataService records = mock(MemberDataService.class);
    when(records.requireMember("owner")).thenReturn(Map.of("email", "owner"));
    MemoryService memory = mock(MemoryService.class);
    when(memory.ownerRelated("owner", null, "내 나이가 뭐야?"))
        .thenReturn(List.of("나는 25살이야"));
    Ai ai = mock(Ai.class);
    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap()))
        .thenThrow(new IllegalStateException("captured"));
    ObjectMapper json = new ObjectMapper();
    OwnerConversationService service = new OwnerConversationService(mock(SessionDao.class), mock(MessageDao.class),
        mock(RunDao.class), records, json, mock(TransactionTemplate.class), Catalog.load(json),
        new AiSchemas(), ai, mock(MessageWriter.class), mock(ContextService.class), memory, mock(com.example.everme.dao.ProfileDao.class));
    assertThrows(IllegalStateException.class, () -> service.message("owner", null, "", "내 나이가 뭐야?"));
    ArgumentCaptor<Map> input = ArgumentCaptor.forClass(Map.class);
    verify(ai).structured(eq("answer"), anyString(), input.capture(), anyMap());
    assertEquals(List.of("나는 25살이야"), input.getValue().get("pastUserStatements"));
    when(memory.ownerRelated("owner", null, "내 나이가 뭐야?")).thenThrow(new RuntimeException("offline"));
    assertThrows(IllegalStateException.class, () -> service.message("owner", null, "", "내 나이가 뭐야?"));
    verify(ai, times(2)).structured(eq("answer"), anyString(), anyMap(), anyMap());
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3, 4})
  @SuppressWarnings("unchecked")
  void ownerReplyStoresLevelReasonAndPolicyTogetherWithOriginal(int level) throws Exception {
    ObjectMapper json = new ObjectMapper();
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    RunDao runs = mock(RunDao.class);
    MemberDataService records = mock(MemberDataService.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    Ai ai = mock(Ai.class);
    Map<String, Object> member = Map.of("email", "owner");
    when(records.requireMember("owner")).thenReturn(member);
    when(records.lockMember("owner")).thenReturn(member);
    when(records.nextId("sessions", "session_id")).thenReturn(42L);
    when(records.nextId("session_messages", "id")).thenReturn(1L);
    when(records.requireBatch("owner", 42L)).thenReturn(Map.of("id", 42L, "topic", "", "analysis", "{}"));
    when(sessions.selectSessionForUpdate(42L)).thenReturn(Map.of("owner_email", "owner", "viewer_email", "owner", "conversation_type", "owner"));
    doAnswer(call -> { ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class)); return null; })
        .when(tx).executeWithoutResult(any());
    when(ai.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
    when(ai.structured(eq("answer"), eq(com.example.everme.prompt.Prompts.OWNER_REPLY_WITH_CLASSIFICATION), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("assistant", "응답", "requestedMemory", level == 1 ? "등산을 좋아한다" : "", "userMessageClassification",
            Map.of("level", "L" + level, "reason", "사용자 발언의 정보 유형에 따라 판정했습니다.")), "mock", 0, 0, 0));
    OwnerConversationService service = new OwnerConversationService(sessions, messages, runs, records, json, tx,
        Catalog.load(json), new AiSchemas(), ai, new MessageWriter(sessions, messages, json),
        mock(ContextService.class), mock(MemoryService.class), mock(com.example.everme.dao.ProfileDao.class));
    service.message("owner", null, "", "사용자 발언");
    verify(sessions).insertOwnerSession(42L, "owner", "사용자 발언");
    ArgumentCaptor<String> metadata = ArgumentCaptor.forClass(String.class);
    verify(messages).insertSessionMessage(eq(1L), anyString(), anyString(), metadata.capture(), eq("pending"));
    Map<String, Object> stored = json.readValue(metadata.getValue(), Map.class);
    assertEquals(level, stored.get("access_level"));
    assertEquals("L" + level, JsonUtils.path(stored, "classification", "level"));
    assertEquals(Prompts.MESSAGE_CLASSIFICATION_POLICY_VERSION, JsonUtils.path(stored, "classification", "policyVersion"));
    assertEquals("사용자 발언", stored.get("user_text"));
    if (level == 1) verify(records).updateRequestedMemory("owner", 1L, "등산을 좋아한다", "L1");
    else verify(records, never()).updateRequestedMemory(anyString(), anyLong(), anyString(), anyString());

    if (level == 1) {
      when(ai.streamStructured(eq("answer"), anyString(), anyMap(), anyMap(), any()))
          .thenReturn(new Ai.Result(Map.of("assistant", "reply", "userMessageClassification",
              Map.of("level", "L1", "reason", "ordinary")), "mock", 0, 0, 0));
      clearInvocations(messages);
      assertThrows(java.util.concurrent.CancellationException.class,
          () -> service.message("owner", null, "", "stop", delta -> {}, () -> true));
      verify(messages, never()).insertSessionMessage(anyLong(), anyString(), anyString(), anyString(), anyString());
    }

    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("assistant", "응답", "userMessageClassification", Map.of("level", "L9", "reason", "invalid")), "mock", 0, 0, 0));
    clearInvocations(messages);
    assertThrows(RuntimeException.class, () -> service.message("owner", null, "", "invalid"));
    verify(messages, never()).insertSessionMessage(anyLong(), anyString(), anyString(), anyString(), anyString());
  }
}
