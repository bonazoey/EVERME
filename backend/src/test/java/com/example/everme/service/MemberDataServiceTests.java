package com.example.everme.service;

import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;

import com.example.everme.common.ApiException;
import com.example.everme.common.SqlIdentifiers;

class MemberDataServiceTests {
  private final MemberDao memberDao = mock(MemberDao.class);
  private final SessionDao sessionDao = mock(SessionDao.class);
  private final MemberDataService service = new MemberDataService(memberDao, sessionDao, null, null, null, null, null, null);

  @Test
  void queriesUserWithoutAddingRunState() {
    Map<String, Object> row = Map.of("email", "member@example.test");
    when(memberDao.selectMember("member@example.test")).thenReturn(row);
    assertNull(service.requireMember("member@example.test").get("run_state"));
    assertNull(row.get("run_state"));
    when(memberDao.selectMemberForUpdate("member@example.test")).thenReturn(row);
    assertEquals(row, service.lockMember("member@example.test"));
  }

  @Test
  void rejectsMissingRecords() {
    when(memberDao.selectMember("member@example.test")).thenReturn(null);
    when(sessionDao.selectOwnerSession("member@example.test", 2L)).thenReturn(null);
    when(memberDao.selectMemberForUpdate("member@example.test")).thenReturn(null);
    assertThrows(ApiException.class, () -> service.requireMember("member@example.test"));
    assertThrows(ApiException.class, () -> service.requireBatch("member@example.test", 2L));
    assertNull(service.lockMember("member@example.test"));
  }

  @Test
  void invalidEmailIsRejectedBeforeDatabaseOrModelCall() {
    assertThrows(ApiException.class, () -> service.createMember("not-an-email", "회원", "설정"));
    verifyNoInteractions(memberDao, sessionDao);
  }

  @Test
  void existingEmailIsRejectedBeforePersonaGeneration() {
    when(memberDao.selectMember("member@example.test"))
        .thenReturn(Map.of("email", "member@example.test"));
    assertThrows(ApiException.class,
        () -> service.createMember("member@example.test", "회원", "설정"));
  }

  @Test
  void rejectsUnsafeIdentifiersBeforeQuery() {
    assertThrows(IllegalArgumentException.class, () -> service.nextId("users; DROP TABLE users", "id"));
    assertThrows(IllegalArgumentException.class,
        () -> SqlIdentifiers.profileColumns(java.util.Set.of("score; DROP TABLE users")));
    verifyNoInteractions(memberDao, sessionDao);
  }
}
