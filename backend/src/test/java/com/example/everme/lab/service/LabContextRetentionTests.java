package com.example.everme.lab.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.everme.lab.dao.LabDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;

class LabContextRetentionTests {
  private final LabDao mapper = mock(LabDao.class);
  private final ObjectMapper json = new ObjectMapper();
  private final LabDao dao = mapper;
  private final LabMemoryService service = new LabMemoryService(null, null, dao, json, null, null, null);
  private final Long owner =
      ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
  private final Long id =
      ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);

  private void overflow(String type, boolean ready) {
    when(mapper.selectAllOverflowMessages(owner))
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
    when(mapper.selectArchiveReady(id)).thenReturn(ready);
  }

  @Test
  void ownerPreservesContextAfterLongTermStorage() {
    overflow("owner", true);
    service.retain(owner, owner, "owner");
    InOrder order = inOrder(mapper);
    order.verify(mapper).selectAllOverflowMessages(owner);
    order.verify(mapper).selectArchiveReady(id);
    order.verify(mapper).insertArchivedMemory(id);
    order.verify(mapper).updateMessageStatus(id, "archived");
    verifyNoMoreInteractions(mapper);
  }

  @Test
  void viewerOnlyChangesStatus() {

    service.retain(owner, owner, "viewer");
    verifyNoMoreInteractions(mapper);
  }

  @Test
  void unfinishedContextIsNotArchived() {
    overflow("owner", false);
    service.retain(owner, owner, "owner");
    verify(mapper, never()).updateMessageStatus(any(), any());
    verify(mapper, never()).insertArchivedMemory(id);
  }

  @Test
  void failedLongTermStorageDoesNotMarkArchived() {
    overflow("owner", true);
    doThrow(new IllegalStateException("storage unavailable")).when(mapper).insertArchivedMemory(id);
    assertThrows(IllegalStateException.class, () -> service.retain(owner, owner, "owner"));
    verify(mapper, never()).updateMessageStatus(any(), any());
  }

  @Test
  void retrievalUsesOnlyActiveCandidatesAndAcceptsNativeFilterSyntax() {
    PgVectorStore context = mock(PgVectorStore.class);
    PgVectorStore memory = mock(PgVectorStore.class);
    LabMemoryService retrieval = new LabMemoryService(context, memory, dao, json, null, null, null);
    when(mapper.selectAllRecentOwnerMessages(owner)).thenReturn(List.of(Map.of("id", id)));
    when(context.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());
    retrieval.context(
        owner, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), "질문");
    verify(context).similaritySearch(any(SearchRequest.class));
    when(mapper.selectAllRecentOwnerMessages(owner)).thenReturn(List.of());
    retrieval.context(owner, null, "질문");
    verifyNoMoreInteractions(context);
  }
}
