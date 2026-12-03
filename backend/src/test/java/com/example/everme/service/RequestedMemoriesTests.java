package com.example.everme.service;

import com.example.everme.support.RequestedMemories;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestedMemoriesTests {
  @Test
  void persistenceLocksMemberBeforeMergingAndWritingMemories() throws Exception {
    var dao = mock(com.example.everme.dao.MemberDao.class);
    var tx = mock(org.springframework.transaction.support.TransactionTemplate.class);
    doAnswer(call -> {
      java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action = call.getArgument(0);
      action.accept(mock(org.springframework.transaction.TransactionStatus.class));
      return null;
    }).when(tx).executeWithoutResult(any());
    var json = new com.fasterxml.jackson.databind.ObjectMapper();
    when(dao.selectRequestedMemoriesForUpdate("owner"))
        .thenReturn(json.writeValueAsString(List.of(memory("912", "설윤을 좋아함.", "L1"))));
    when(dao.selectRequestedMemorySources(eq("owner"), anyList()))
        .thenReturn(List.of(memory("912", "설윤을 좋아함.", "L1")));
    var service = new MemberDataService(dao, null, json, tx, null, null, null, null);
    service.updateRequestedMemory("owner", 922L, "설윤을 좋아한다.", "L1");
    var saved = org.mockito.ArgumentCaptor.forClass(String.class);
    var order = inOrder(dao);
    order.verify(dao).selectRequestedMemoriesForUpdate("owner");
    order.verify(dao).updateRequestedMemories(eq("owner"), saved.capture());
    var result = json.readTree(saved.getValue());
    assertEquals(2, result.size());
    assertEquals(1, result.get(0).get("sourceMessageIds").size());
    assertFalse(result.get(0).has("sources"));
    service.closeMemoryMerges();
  }

  private Map<String, Object> memory(String id, String text, String level) {
    return Map.of("sourceMessageId", id, "text", text, "level", level, "createdAt", "2026-12-03");
  }

  @Test
  void preservesDifferentSourcesWithoutNormalizingOrMergingTheirWording() {
    var existing = List.of(memory("912", "사용자는 설윤을 좋아함.", "L1"),
        memory("915", "사용자는 맘모스 브레드를 좋아한다.", "L1"),
        memory("922", "사용자는 설윤을 좋아한다.", "L2"));
    var result = RequestedMemories.update(existing, 923L, "사용자는 설윤을 좋아해요.", "L1");
    assertEquals(4, result.size());
    assertEquals(List.of("912"), result.getFirst().get("sourceMessageIds"));
    assertEquals("사용자는 설윤을 좋아함.", result.getFirst().get("text"));
    assertEquals("사용자는 설윤을 좋아해요.", result.getLast().get("text"));
    var identical = RequestedMemories.update(result, 924L, "사용자는 설윤을 좋아해요.", "L1");
    assertEquals(5, identical.size());
  }

  @Test
  void deletionKeepsOtherEvidenceAndRestoresRemainingSensitivity() {
    var merged = RequestedMemories.update(List.of(memory("912", "설윤을 좋아함.", "L1")),
        922L, "설윤을 좋아한다.", "L3");
    var remaining = RequestedMemories.update(merged, 922L, "", "");
    assertEquals(1, remaining.size());
    assertEquals(List.of("912"), remaining.getFirst().get("sourceMessageIds"));
    assertEquals("L1", remaining.getFirst().get("level"));
    assertTrue(RequestedMemories.update(remaining, 912L, "", "").isEmpty());
  }

  @Test
  void correctionMovesOnlyEditedSourceAndNeverMergesNegationOrDifferentConditions() {
    var merged = RequestedMemories.update(List.of(memory("912", "설윤을 좋아함.", "L1")),
        922L, "설윤을 좋아한다.", "L1");
    var corrected = RequestedMemories.update(merged, 922L, "설윤을 좋아하지 않는다.", "L1");
    assertEquals(2, corrected.size());
    assertEquals(List.of("912"), corrected.getFirst().get("sourceMessageIds"));
    var conditional = RequestedMemories.update(corrected, 924L, "어릴 때 설윤을 좋아함.", "L1");
    assertEquals(3, conditional.size());
    assertEquals(3, RequestedMemories.update(conditional, 924L, "어릴 때 설윤을 좋아함.", "L1").size());
  }
}
