package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.everme.dao.CloneAccessHistoryDao;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 클론 접근 이력이 요청을 막지 않고 남는지, 소유자 본인 이용은 빼는지, 조회 형식이 맞는지 확인한다.
class AccessHistoryServiceTests {
  private CloneAccessHistoryDao dao;
  private AccessHistoryService service;

  @BeforeEach
  void setup() {
    dao = mock(CloneAccessHistoryDao.class);
    service = new AccessHistoryService(dao);
  }

  @Test
  void recordsAllowedAndDeniedAccess() {
    service.allowed("owner@x", "viewer@x", 5L, AccessHistoryService.MESSAGE_SEND, 2, null);
    service.denied("owner@x", "viewer@x", null, AccessHistoryService.CONVERSATION_START, AccessHistoryService.NO_ACTIVE_GRANT, null);
    verify(dao).insertCloneAccessHistory("owner@x", "viewer@x", 5L, "message.send", "allowed", null, 2);
    verify(dao).insertCloneAccessHistory("owner@x", "viewer@x", null, "conversation.start", "denied", "no_active_grant", null);
  }

  @Test
  void skipsOwnerOwnUseAndMissingEmails() {
    service.allowed("owner@x", "OWNER@x", 5L, AccessHistoryService.MESSAGE_SEND, 4, null);
    service.denied(null, "viewer@x", null, AccessHistoryService.CONVERSATION_START, AccessHistoryService.NO_ACTIVE_GRANT, null);
    verify(dao, never()).insertCloneAccessHistory(any(), any(), any(), anyString(), anyString(), any(), any());
  }

  @Test
  void storageFailureDoesNotBreakRequest() {
    when(dao.insertCloneAccessHistory(any(), any(), any(), anyString(), anyString(), any(), any())).thenThrow(new IllegalStateException("db down"));
    assertDoesNotThrow(() -> service.allowed("owner@x", "viewer@x", 5L, AccessHistoryService.MESSAGE_SEND, 2, null));
  }

  @Test
  void evidenceWithHiddenSourceIsLevelLimited() {
    service.evidenceRead("owner@x", "viewer@x", 5L, 1, Map.of("sources", List.of(Map.of("id", "a"), Map.of("id", "b", "hidden", true))));
    service.evidenceRead("owner@x", "viewer@x", 6L, 3, Map.of("sources", List.of(Map.of("id", "a"))));
    verify(dao).insertCloneAccessHistory("owner@x", "viewer@x", 5L, "evidence.read", "allowed", "level_limited", 1);
    verify(dao).insertCloneAccessHistory("owner@x", "viewer@x", 6L, "evidence.read", "allowed", null, 3);
  }

  @Test
  void historyPagesNewestRowsWithNames() {
    Map<String, Object> row = new HashMap<>();
    row.put("id", 9L);
    row.put("viewer_email", "viewer@x");
    row.put("viewer_name", "김민수");
    row.put("session_id", 5L);
    row.put("action", "evidence.read");
    row.put("result", "allowed");
    row.put("reason_code", "level_limited");
    row.put("access_level", 1);
    row.put("created_at", "2026-12-03T06:00:00Z");
    row.put("question", "요즘 취미가 뭐예요?");
    when(dao.selectAllCloneAccessHistoryForOwner("owner@x", null, false, 100, 200)).thenReturn(List.of(row));
    when(dao.selectCloneAccessHistoryCount("owner@x", null, false)).thenReturn(201L);
    Map<String, Object> result = service.history("owner@x", " ", false, 2, 500);
    assertEquals(100, result.get("size"));
    assertEquals(201L, result.get("total"));
    Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
    assertEquals("김민수", item.get("viewerName"));
    assertEquals("level_limited", item.get("reasonCode"));
    assertEquals(5L, item.get("sessionId"));
    assertEquals("요즘 취미가 뭐예요?", item.get("question"));
  }

  @Test
  void historyFiltersOneViewerWithinOwner() {
    when(dao.selectAllCloneAccessHistoryForOwner("owner@x", "viewer@x", true, 50, 50)).thenReturn(List.of());
    when(dao.selectCloneAccessHistoryCount("owner@x", "viewer@x", true)).thenReturn(51L);
    assertEquals(51L, service.history("owner@x", " viewer@x ", true, 1, 50).get("total"));
    verify(dao).selectAllCloneAccessHistoryForOwner("owner@x", "viewer@x", true, 50, 50);
  }

  @Test
  void viewersShowLatestAccessAndCount() {
    Map<String, Object> row = new HashMap<>();
    row.put("viewer_email", "viewer@x");
    row.put("viewer_name", "박지은");
    row.put("last_access_at", "2026-12-03T07:39:13Z");
    row.put("access_count", 4L);
    row.put("question_count", 2L);
    row.put("current_level", 3);
    row.put("grant_status", "active");
    row.put("group_name", "친구");
    when(dao.selectAllCloneAccessViewersForOwner("owner@x", 20, 0)).thenReturn(List.of(row));
    when(dao.selectCloneAccessViewerCount("owner@x")).thenReturn(1L);
    Map<String, Object> result = service.viewers("owner@x", 0, 20);
    Map<?, ?> item = (Map<?, ?>) ((List<?>) result.get("items")).get(0);
    assertEquals("2026-12-03T07:39:13Z", item.get("lastAccessAt"));
    assertEquals(4L, item.get("accessCount"));
    assertEquals(2L, item.get("questionCount"));
    assertEquals(3, item.get("currentLevel"));
    assertEquals("active", item.get("grantStatus"));
    assertEquals("친구", item.get("groupName"));
    assertEquals(1L, result.get("total"));
  }
}
