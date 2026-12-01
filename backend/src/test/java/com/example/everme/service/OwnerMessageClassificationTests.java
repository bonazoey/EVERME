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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerMessageClassificationTests {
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
    when(ai.structured(eq("answer"), eq(Prompts.OWNER_REPLY_WITH_CLASSIFICATION), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("assistant", "응답", "userMessageClassification",
            Map.of("level", "L" + level, "reason", "사용자 발언의 정보 유형에 따라 판정했습니다.")), "mock", 0, 0, 0));
    OwnerConversationService service = new OwnerConversationService(sessions, messages, runs, records, json, tx,
        Catalog.load(json), new AiSchemas(), ai, new MessageWriter(sessions, messages, json),
        mock(ContextService.class), mock(MemoryService.class));
    service.message("owner", null, "", "사용자 발언");
    ArgumentCaptor<String> metadata = ArgumentCaptor.forClass(String.class);
    verify(messages).insertSessionMessage(eq(1L), anyString(), anyString(), metadata.capture(), eq("pending"));
    Map<String, Object> stored = json.readValue(metadata.getValue(), Map.class);
    assertEquals(level, stored.get("access_level"));
    assertEquals("L" + level, JsonUtils.path(stored, "classification", "level"));
    assertEquals(Prompts.MESSAGE_CLASSIFICATION_POLICY_VERSION, JsonUtils.path(stored, "classification", "policyVersion"));
    assertEquals("사용자 발언", stored.get("user_text"));

    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("assistant", "응답", "userMessageClassification", Map.of("level", "L9", "reason", "invalid")), "mock", 0, 0, 0));
    clearInvocations(messages);
    assertThrows(RuntimeException.class, () -> service.message("owner", null, "", "invalid"));
    verify(messages, never()).insertSessionMessage(anyLong(), anyString(), anyString(), anyString(), anyString());
  }
}
