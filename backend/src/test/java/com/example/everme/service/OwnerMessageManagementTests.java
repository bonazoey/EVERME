package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.exception.ApiException;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.entity.SessionMessages;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerMessageManagementTests {
  private SessionMessages correction(String text) {
    SessionMessages message = new SessionMessages();
    message.setSessionId(42L);
    message.setId(7L);
    message.setUserText(text);
    return message;
  }
  private MessageDao messages;
  private MemberDataService records;
  private ContextService contexts;
  private Ai ai;
  private SessionDao sessions;
  private OwnerConversationService service;

  @BeforeEach
  void setup() throws Exception {
    ObjectMapper json = new ObjectMapper();
    sessions = mock(SessionDao.class);
    messages = mock(MessageDao.class);
    records = mock(MemberDataService.class);
    contexts = mock(ContextService.class);
    ai = mock(Ai.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    when(tx.execute(any())).thenAnswer(call ->
        ((org.springframework.transaction.support.TransactionCallback<?>) call.getArgument(0))
            .doInTransaction(mock(TransactionStatus.class)));
    doAnswer(call -> {
      ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    service = new OwnerConversationService(sessions, messages,  records, json, tx,
        Catalog.load(json), new AiSchemas(), ai, new MessageWriter(sessions, messages, json),
        contexts, mock(MemoryService.class), mock(com.example.everme.dao.ProfileDao.class));
    when(records.requireBatch("owner", 42L))
        .thenReturn(Map.of("id", 42L, "topic", "여행", "analysis", "{\"ownerAnalyzedThrough\":0}"));
    when(records.requireMember("owner")).thenReturn(Map.of("email", "owner"));
    when(records.lockMember("owner")).thenReturn(Map.of("email", "owner"));
    when(contexts.prepareBefore(42L, 7L)).thenReturn(Map.of("recent", List.of(), "summaries", List.of()));
    when(messages.selectOwnerMessage("owner", 42L, 7L))
        .thenReturn(Map.of("id", 7L, "status", "pending", "pair_no", 1L,
            "user_text", "기존 발언", "assistant_text", "기존 답변"));
    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap())).thenReturn(new Ai.Result(
        Map.of("assistant", "새로운 답변", "userMessageClassification", Map.of("level", "L2", "reason", "판정 이유")), "mock", 0, 0, 0));
    when(ai.embed(anyList())).thenReturn(List.of(new float[]{0.1f}));
  }

  @Test
  void correctionUpdatesTheOriginalAndChatContext() {
    when(messages.updateOwnerMessageReply(eq("owner"), eq(42L), eq(7L), eq("정정한 발언"), eq("새로운 답변"),
        eq("기존 발언"), eq("기존 답변"), anyString(), anyString())).thenReturn(1);
    service.correctMessage("owner", correction("정정한 발언"));
    verify(contexts).correctMessage(7L, "정정한 발언", "새로운 답변");
    org.mockito.ArgumentCaptor<Map> input = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(ai).structured(eq("answer"), anyString(), input.capture(), anyMap());
    assertEquals("정정한 발언", input.getValue().get("content"));
  }

  @Test
  void regenerationKeepsUserTextAndReplacesOnlyTheReply() {
    when(messages.updateOwnerMessageReply(eq("owner"), eq(42L), eq(7L), eq("기존 발언"), eq("새로운 답변"),
        eq("기존 발언"), eq("기존 답변"), anyString(), anyString())).thenReturn(1);
    service.regenerateMessage("owner", 42L, 7L);
    org.mockito.ArgumentCaptor<Map> input = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(ai).structured(eq("answer"), contains("새로고침"), input.capture(), anyMap());
    assertEquals("기존 발언", input.getValue().get("content"));
    assertEquals("기존 답변", input.getValue().get("previousAnswer"));
    verify(contexts).correctMessage(7L, "기존 발언", "새로운 답변");
  }

  @Test
  void analyzedSourceCannotBeChangedOrDeactivated() {
    when(records.requireBatch("owner", 42L))
        .thenReturn(Map.of("id", 42L, "topic", "여행",
            "analysis", "{\"ownerAnalyzedThrough\":1}"));
    assertEquals(409, assertThrows(ApiException.class,
        () -> service.correctMessage("owner", correction("정정"))).status());
    assertEquals(409, assertThrows(ApiException.class,
        () -> service.regenerateMessage("owner", 42L, 7L)).status());
    assertEquals(409, assertThrows(ApiException.class,
        () -> service.deactivateMessage("owner", 42L, 7L)).status());
    verify(messages, never()).updateOwnerMessageReply(anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyString(), any());
    verify(messages, never()).deactivateOwnerMessage(anyString(), anyLong(), anyLong());
  }

  @Test
  void failedRegenerationLeavesTheSavedConversationUntouched() {
    when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap())).thenThrow(new IllegalStateException("offline"));
    assertThrows(IllegalStateException.class, () -> service.correctMessage("owner", correction("새 발언")));
    verify(messages, never()).updateOwnerMessageReply(anyString(), anyLong(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyString(), any());
    verify(contexts, never()).correctMessage(anyLong(), anyString(), anyString());
  }

  @Test
  void concurrentChangeRejectsRegeneratedAnswerWithoutChangingContext() {
    assertEquals(409, assertThrows(ApiException.class,
        () -> service.correctMessage("owner", correction("새 발언"))).status());
    verify(contexts, never()).correctMessage(anyLong(), anyString(), anyString());
  }

  @Test
  void deactivationRemovesTheOriginalFromChatContext() {
    when(messages.deactivateOwnerMessage("owner", 42L, 7L)).thenReturn(1);
    assertFalse(service.deactivateMessage("owner", 42L, 7L));
    verify(contexts).deactivateMessage(7L);
    verify(contexts, never()).deactivateSession(anyLong());
  }

  @Test
  void deletingLastMessageAlsoDeletesEmptyConversation() {
    when(messages.deactivateOwnerMessage("owner", 42L, 7L)).thenReturn(1);
    when(sessions.deactivateEmptyOwnerSession("owner", 42L)).thenReturn(1);
    assertTrue(service.deactivateMessage("owner", 42L, 7L));
    verify(sessions).selectSessionForUpdate(42L);
    verify(contexts).deactivateMessage(7L);
    verify(contexts).deactivateSession(42L);
  }

  @Test
  void deletingConversationDeactivatesItsContext() {
    when(sessions.deactivateOwnerSession("owner", 42L)).thenReturn(1);
    service.deactivate("owner", 42L);
    verify(contexts).deactivateSession(42L);
  }

  @Test
  void missingConversationDoesNotChangeContext() {
    assertEquals(404, assertThrows(ApiException.class,
        () -> service.deactivate("other", 42L)).status());
    verify(contexts, never()).deactivateSession(anyLong());
  }

  @Test
  void audioReadsOnlyTheOwnersSavedAnswer() {
    when(messages.selectOwnerMessage("owner", 42L, 7L))
        .thenReturn(Map.of("id", 7L, "assistant_text", "저장된 답변"));
    assertEquals("저장된 답변", service.assistantText("owner", 42L, 7L));

    when(records.requireBatch("other", 42L)).thenThrow(new ApiException(404, "대화방 없음"));
    assertEquals(404, assertThrows(ApiException.class,
        () -> service.assistantText("other", 42L, 7L)).status());
    verify(messages, never()).selectOwnerMessage("other", 42L, 7L);
  }
}
