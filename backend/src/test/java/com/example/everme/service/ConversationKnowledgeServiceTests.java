package com.example.everme.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.ConversationSearchDao;
import com.example.everme.entity.ConversationSearchDocuments;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConversationKnowledgeServiceTests {
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void updatesContextAndSplitsOnTopicChangeOrTwentyPairBoundary(boolean topicChanges) throws Exception {
    ConversationSearchDao dao = mock(ConversationSearchDao.class);
    Ai ai = mock(Ai.class);
    ObjectMapper json = new ObjectMapper();
    TransactionTemplate tx = mock(TransactionTemplate.class);
    when(tx.execute(any())).thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(new SimpleTransactionStatus()));
    doAnswer(call -> { ((java.util.function.Consumer<TransactionStatus>) call.getArgument(0)).accept(new SimpleTransactionStatus()); return null; }).when(tx).executeWithoutResult(any());
    AtomicReference<Map<String, Object>> state = new AtomicReference<>(new HashMap<>(Map.of("version", 1, "dirty", true)));
    when(dao.selectSession(1L)).thenAnswer(call -> Map.of("is_active", true, "knowledge_state", json.writeValueAsString(state.get())));
    when(dao.selectSessionForUpdate(1L)).thenAnswer(call -> Map.of("is_active", true, "knowledge_state", json.writeValueAsString(state.get())));
    when(dao.updateState(eq(1L), anyString())).thenAnswer(call -> { state.set(json.readValue(call.getArgument(1, String.class), Map.class)); return 1; });
    List<Map<String, Object>> pairs = new ArrayList<>();
    int pairCount = topicChanges ? 3 : 21;
    for (long id = 1; id <= pairCount; id++) pairs.add(Map.of("id", id, "user_text", id == 1 ? "응" : "사과", "assistant_text", "어떤 과일 좋아해?", "access_level", 1, "raw_version", "1", "fingerprint", "hash" + id));
    when(dao.selectAllIndexPairs(1L)).thenReturn(pairs);
    when(dao.selectLatestDocument(1L)).thenReturn(null);
    java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
    when(ai.structured(anyString(), anyString(), anyMap(), anyMap())).thenAnswer(call -> new Ai.Result(Map.of("action", topicChanges && requests.incrementAndGet() == 3 ? "INSERT" : "UPDATE", "content", "사용자는 좋아하는 과일로 사과를 답했다."), "test", 0, 0, 0, 0, 0));
    when(ai.embed(anyList())).thenReturn(List.of(new float[]{1, 0, 0}));
    ConversationKnowledgeService service = new ConversationKnowledgeService(null, null, null, null, null, ai, dao, json, new AiSchemas(), tx, mock(ConversationAccessService.class), null);
    try {
      service.indexConversation(1L);
      ArgumentCaptor<ConversationSearchDocuments> documents = ArgumentCaptor.forClass(ConversationSearchDocuments.class);
      verify(dao, times(pairCount)).insertDocument(documents.capture());
      assertEquals(1, documents.getAllValues().get(pairCount - 2).getSegmentNo());
      assertEquals(2, documents.getAllValues().get(pairCount - 1).getSegmentNo());
      assertTrue(documents.getAllValues().get(pairCount - 1).getSources().contains("CONTEXT"));
      assertFalse((Boolean) state.get().get("dirty"));
      assertFalse(state.get().containsKey("lease"));
      assertEquals(pairCount, ((Number) state.get().get("through")).longValue());
    } finally { service.close(); }
  }

  @Test
  void revokedGrantIsRejectedBeforeAnySearchOrEmbedding() {
    Ai ai = mock(Ai.class);
    ConversationAccessService access = mock(ConversationAccessService.class);
    when(access.requireCloneAccess("owner", "viewer")).thenReturn(1);
    ConversationSearchDao dao = mock(ConversationSearchDao.class);
    ConversationKnowledgeService service = new ConversationKnowledgeService(null, null, null, null, null, ai, dao, new ObjectMapper(), new AiSchemas(), null, access, null);
    try {
      assertThrows(RuntimeException.class, () -> service.searchRecords("owner", "viewer", null, 2, "과일", List.of(), true, 0));
      verifyNoInteractions(ai, dao);
    } finally { service.close(); }
  }
}
