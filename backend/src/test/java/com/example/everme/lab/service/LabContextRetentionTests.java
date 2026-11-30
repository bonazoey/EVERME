package com.example.everme.lab.service;

import com.example.everme.lab.dao.LabMessageDao;
import com.example.everme.lab.dao.LabMemoryDao;
import com.example.everme.lab.dao.LabSessionDao;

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

class LabContextRetentionTests {
  private final LabSessionDao labSessionDao = mock(LabSessionDao.class);
  private final LabMessageDao labMessageDao = mock(LabMessageDao.class);
  private final LabMemoryDao labMemoryDao = mock(LabMemoryDao.class);
  private final ObjectMapper json = new ObjectMapper();
  private final LabMemoryService service = new LabMemoryService(null, null, labSessionDao, labMessageDao, labMemoryDao, json, null, null, null);
  private final Long owner =
      ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
  private final Long id =
      ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);

  private void overflow(String type, boolean ready) {
    when(labMemoryDao.selectAllOverflowMessages(owner))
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
    when(labMemoryDao.selectArchiveReady(id)).thenReturn(ready);
  }

  @Test
  void ownerPreservesContextAfterLongTermStorage() {
    overflow("owner", true);
    service.retain(owner, owner, "owner");
    InOrder order = inOrder(labMessageDao, labMemoryDao);
    order.verify(labMemoryDao).selectAllOverflowMessages(owner);
    order.verify(labMemoryDao).selectArchiveReady(id);
    order.verify(labMemoryDao).insertArchivedMemory(id);
    order.verify(labMessageDao).updateMessageStatus(id, "archived");
    verifyNoMoreInteractions(labMessageDao, labMemoryDao);
  }

  @Test
  void viewerOnlyChangesStatus() {

    service.retain(owner, owner, "viewer");
    verifyNoMoreInteractions(labMessageDao, labMemoryDao);
  }

  @Test
  void unfinishedContextIsNotArchived() {
    overflow("owner", false);
    service.retain(owner, owner, "owner");
    verify(labMessageDao, never()).updateMessageStatus(any(), any());
    verify(labMemoryDao, never()).insertArchivedMemory(id);
  }

  @Test
  void failedLongTermStorageDoesNotMarkArchived() {
    overflow("owner", true);
    doThrow(new IllegalStateException("storage unavailable")).when(labMemoryDao).insertArchivedMemory(id);
    assertThrows(IllegalStateException.class, () -> service.retain(owner, owner, "owner"));
    verify(labMessageDao, never()).updateMessageStatus(any(), any());
  }

  @Test
  void retrievalUsesOnlyActiveCandidatesAndAcceptsNativeFilterSyntax() {
    PgVectorStore context = mock(PgVectorStore.class);
    PgVectorStore memory = mock(PgVectorStore.class);
    LabMemoryService retrieval = new LabMemoryService(context, memory, labSessionDao, labMessageDao, labMemoryDao, json, null, null, null);
    when(labMessageDao.selectAllRecentOwnerMessages(owner)).thenReturn(List.of(Map.of("id", id)));
    when(context.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
    retrieval.context(
        owner, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), "질문");
    verify(context).similaritySearch(any(SearchRequest.class));
    when(labMessageDao.selectAllRecentOwnerMessages(owner)).thenReturn(List.of());
    retrieval.context(owner, null, "질문");
    verifyNoMoreInteractions(context);
  }
}
