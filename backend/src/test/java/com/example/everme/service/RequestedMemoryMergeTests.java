package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MemberDao;
import com.example.everme.prompt.Prompts;
import com.example.everme.support.RequestedMemories;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestedMemoryMergeTests {
  private final ObjectMapper json = new ObjectMapper();

  private List<Map<String, Object>> memories() {
    return List.of(Map.of("text", "사용자는 설윤을 좋아한다.", "sourceMessageId", "912", "level", "L1", "createdAt", "first"),
        Map.of("text", "가장 좋아하는 가수는 설윤이다.", "sourceMessageId", "922", "level", "L3", "createdAt", "second"));
  }

  private Map<String, Object> proposal(String kind, List<String> ids) {
    return Map.of("overview", "설윤을 좋아하는 사용자예요.", "overviewSourceMessageIds", List.of("912"),
        "groups", List.of(Map.of("kind", kind, "text", "사용자가 가장 좋아하는 가수는 설윤이다.", "sourceMessageIds", ids)));
  }

  @Test
  void backgroundWorkStartsOnlyAfterCommit() throws Exception {
    MemberDao dao = mock(MemberDao.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    doAnswer(call -> {
      Consumer<TransactionStatus> action = call.getArgument(0);
      action.accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    when(dao.selectRequestedMemoriesForUpdate("owner")).thenReturn("[]");
    var service = new MemberDataService(dao, null, json, tx, null, new AiSchemas(), mock(Ai.class), null);
    org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
    try {
      service.updateRequestedMemory("owner", 912L, "설윤을 좋아한다.", "L1");
      verify(dao, never()).selectRequestedMemories(anyString());
      var callbacks = org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
      assertEquals(1, callbacks.size());
      callbacks.getFirst().afterCommit();
      verify(dao, timeout(1000)).selectRequestedMemories("owner");
    } finally {
      org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
      service.closeMemoryMerges();
    }
  }

  @Test
  void semanticMergeKeepsAllOriginalsAndHighestLevelAndSupportsDeletion() {
    var merged = RequestedMemories.consolidate(memories(), proposal("COMPLEMENTARY", List.of("912", "922")));
    assertEquals(1, merged.size());
    assertEquals("L3", merged.getFirst().get("level"));
    assertFalse(merged.getFirst().containsKey("sources"));
    assertEquals(List.of("912", "922"), merged.getFirst().get("sourceMessageIds"));
    assertEquals("first", merged.getFirst().get("createdAt"));
    var restored = RequestedMemories.restore(merged, memories());
    var remaining = RequestedMemories.update(restored, 922L, "", "");
    assertEquals("사용자는 설윤을 좋아한다.", remaining.getFirst().get("text"));
    assertEquals("L1", remaining.getFirst().get("level"));
    assertEquals(List.of("912"), remaining.getFirst().get("sourceMessageIds"));
  }

  @Test
  void invalidPartitionsAndMergedConflictsAreRejected() {
    for (var ids : List.of(List.of("912"), List.of("912", "912"), List.of("912", "999"))) {
      assertThrows(IllegalArgumentException.class,
          () -> RequestedMemories.consolidate(memories(), proposal("SAME", ids)));
    }
    assertThrows(IllegalArgumentException.class,
        () -> RequestedMemories.consolidate(memories(), proposal("CONFLICT", List.of("912", "922"))));
  }

  @Test
  void restoresOnlyRemainingOwnedOriginalsAndDropsLegacyNestedSourcesOnSave() {
    var legacy = List.<Map<String, Object>>of(Map.of("text", "병합된 문장", "sources", memories(),
        "sourceMessageIds", List.of("912", "922")));
    var restored = RequestedMemories.restore(legacy, List.of(memories().getFirst()));
    var saved = RequestedMemories.update(restored, 922L, "", "");
    assertEquals(1, saved.size());
    assertEquals("사용자는 설윤을 좋아한다.", saved.getFirst().get("text"));
    assertFalse(saved.getFirst().containsKey("sources"));
    assertEquals(List.of("912"), saved.getFirst().get("sourceMessageIds"));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void overviewUpdatesWithSingleMemoryButRejectsSensitiveOverviewSources(boolean sensitive) throws Exception {
    MemberDao dao = mock(MemberDao.class);
    Ai ai = mock(Ai.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    doAnswer(call -> {
      Consumer<TransactionStatus> action = call.getArgument(0);
      action.accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    var original = sensitive ? memories().getLast() : memories().getFirst();
    var only = List.of(original);
    String snapshot = json.writeValueAsString(only);
    when(dao.selectRequestedMemories("owner")).thenReturn(snapshot);
    when(dao.selectRequestedMemoriesForUpdate("owner")).thenReturn(snapshot);
    when(dao.selectRequestedMemorySources(eq("owner"), anyList())).thenReturn(only);
    when(dao.selectMemoryBasicFacts("owner")).thenReturn("{\"name\":\"사용자\"}");
    String id = (String) original.get("sourceMessageId");
    when(ai.structured(anyString(), eq(Prompts.REQUESTED_MEMORY_MERGE), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("overview", "설윤을 좋아하는 사용자예요.",
            "overviewSourceMessageIds", List.of(id), "groups", List.of(Map.of("kind", "NEW",
                "text", original.get("text"), "sourceMessageIds", List.of(id)))), "mock", 0, 0, 0));
    var service = new MemberDataService(dao, null, json, tx, null, new AiSchemas(), ai, null);
    try {
      service.mergeRequestedMemories("owner");
      if (sensitive) verify(dao, never()).updateMemoryInformation(anyString(), anyString(), anyString(), anyString());
      else verify(dao).updateMemoryInformation(eq("owner"), anyString(), eq("설윤을 좋아하는 사용자예요."), eq("L2"));
    } finally { service.closeMemoryMerges(); }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void persistsOnlyIfSnapshotStillMatches(boolean stale) throws Exception {
    MemberDao dao = mock(MemberDao.class);
    Ai ai = mock(Ai.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    doAnswer(call -> {
      Consumer<TransactionStatus> action = call.getArgument(0);
      action.accept(mock(TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    String snapshot = json.writeValueAsString(memories());
    when(dao.selectRequestedMemories("owner")).thenReturn(snapshot);
    when(dao.selectRequestedMemorySources(eq("owner"), anyList())).thenReturn(memories());
    when(dao.selectMemoryBasicFacts("owner")).thenReturn("{\"name\":\"사용자\"}");
    when(dao.selectRequestedMemoriesForUpdate("owner")).thenReturn(stale ? "[]" : snapshot);
    when(ai.structured(eq("summary"), eq(Prompts.REQUESTED_MEMORY_MERGE), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(proposal("COMPLEMENTARY", List.of("912", "922")), "mock", 0, 0, 0));
    var service = new MemberDataService(dao, null, json, tx, null, new AiSchemas(), ai, null);
    try {
      service.mergeRequestedMemories("owner");
      if (stale) verify(dao, never()).updateMemoryInformation(anyString(), anyString(), anyString(), anyString());
      else {
        var saved = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(dao).updateMemoryInformation(eq("owner"), saved.capture(), eq("설윤을 좋아하는 사용자예요."), eq("L2"));
        assertEquals(1, json.readTree(saved.getValue()).size());
        assertFalse(json.readTree(saved.getValue()).get(0).has("sources"));
      }
    } finally { service.closeMemoryMerges(); }
  }

  @Test
  void modelFailureDoesNotOverwriteSavedMemories() throws Exception {
    MemberDao dao = mock(MemberDao.class);
    Ai ai = mock(Ai.class);
    when(dao.selectRequestedMemories("owner")).thenReturn(json.writeValueAsString(memories()));
    when(dao.selectRequestedMemorySources(eq("owner"), anyList())).thenReturn(memories());
    when(dao.selectMemoryBasicFacts("owner")).thenReturn("{\"name\":\"사용자\"}");
    when(ai.structured(anyString(), anyString(), anyMap(), anyMap())).thenThrow(new RuntimeException("unavailable"));
    var service = new MemberDataService(dao, null, json, mock(TransactionTemplate.class), null, new AiSchemas(), ai, null);
    try {
      assertDoesNotThrow(() -> service.mergeRequestedMemories("owner"));
      verify(dao, never()).updateRequestedMemories(anyString(), anyString());
      verify(dao, never()).updateMemoryInformation(anyString(), anyString(), anyString(), anyString());
    } finally { service.closeMemoryMerges(); }
  }
}
