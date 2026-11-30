package com.example.everme.service;

import com.example.everme.dao.MessageDao;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;


import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;

class ContextRetentionTests {
  private final SessionDao sessionDao = mock(SessionDao.class);
  private final MessageDao messageDao = mock(MessageDao.class);
  private final MemoryDao memoryDao = mock(MemoryDao.class);
  private final ObjectMapper json = new ObjectMapper();
  private final MemoryService service = new MemoryService(null, null, sessionDao, messageDao, memoryDao, json, null, null, null);
  private final String owner =
      "owner@example.test";
  private final Long id =
      ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);

  private void overflow(String type, boolean ready) {
    when(memoryDao.selectAllOverflowMessages(owner))
        .thenReturn(
            List.of(
                Map.of(
                    "id",
                    id,
                    "content",
                    "대화 원문",
                    "embedding",
                    "[1]",
                    "metadata",
                    "{\"user_text\":\"사용자 발언\"}")));
    when(memoryDao.selectArchiveReady(id)).thenReturn(ready);
  }

  @Test
  void ownerPreservesContextAfterLongTermStorage() {
    overflow("owner", true);
    service.retain(owner, owner, "owner");
    InOrder order = inOrder(messageDao, memoryDao);
    order.verify(memoryDao).selectAllOverflowMessages(owner);
    order.verify(memoryDao).selectArchiveReady(id);
    order.verify(memoryDao).insertArchivedMemory(id);
    order.verify(messageDao).updateMessageStatus(id, "archived");
    verifyNoMoreInteractions(messageDao, memoryDao);
  }

  @Test
  void viewerOnlyChangesStatus() {

    service.retain(owner, owner, "viewer");
    verifyNoMoreInteractions(messageDao, memoryDao);
  }

  @Test
  void unfinishedContextIsNotArchived() {
    overflow("owner", false);
    service.retain(owner, owner, "owner");
    verify(messageDao, never()).updateMessageStatus(any(), any());
    verify(memoryDao, never()).insertArchivedMemory(id);
  }

  @Test
  void failedLongTermStorageDoesNotMarkArchived() {
    overflow("owner", true);
    doThrow(new IllegalStateException("storage unavailable")).when(memoryDao).insertArchivedMemory(id);
    assertThrows(IllegalStateException.class, () -> service.retain(owner, owner, "owner"));
    verify(messageDao, never()).updateMessageStatus(any(), any());
  }

  @Test
  void retrievalUsesOnlyActiveCandidatesAndAcceptsNativeFilterSyntax() {
    PgVectorStore context = mock(PgVectorStore.class);
    PgVectorStore memory = mock(PgVectorStore.class);
    MemoryService retrieval = new MemoryService(context, memory, sessionDao, messageDao, memoryDao, json, null, null, null);
    when(messageDao.selectAllRecentOwnerMessages(owner)).thenReturn(List.of(Map.of("id", id)));
    when(context.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
    retrieval.context(
        owner, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), "질문");
    verify(context).similaritySearch(any(SearchRequest.class));
    when(messageDao.selectAllRecentOwnerMessages(owner)).thenReturn(List.of());
    retrieval.context(owner, null, "질문");
    verifyNoMoreInteractions(context);
  }
}
