package com.example.everme.lab.service;

import com.example.everme.dao.MemberDao;
import com.example.everme.lab.dao.LabSessionDao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabSqlIdentifiers;

class LabMemberServiceTests {
  private final MemberDao memberDao = mock(MemberDao.class);
  private final LabSessionDao labSessionDao = mock(LabSessionDao.class);
  private final LabMemberService service = new LabMemberService(memberDao, labSessionDao, null, null, null, null, null, null);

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
    when(labSessionDao.selectOwnerSession("member@example.test", 2L)).thenReturn(null);
    when(memberDao.selectMemberForUpdate("member@example.test")).thenReturn(null);
    assertThrows(LabException.class, () -> service.requireMember("member@example.test"));
    assertThrows(LabException.class, () -> service.requireBatch("member@example.test", 2L));
    assertNull(service.lockMember("member@example.test"));
  }

  @Test
  void invalidEmailIsRejectedBeforeDatabaseOrModelCall() {
    assertThrows(LabException.class, () -> service.createMember("not-an-email", "회원", "설정"));
    verifyNoInteractions(memberDao, labSessionDao);
  }

  @Test
  void existingEmailIsRejectedBeforePersonaGeneration() {
    when(memberDao.selectMember("member@example.test"))
        .thenReturn(Map.of("email", "member@example.test"));
    assertThrows(LabException.class,
        () -> service.createMember("member@example.test", "회원", "설정"));
  }

  @Test
  void rejectsUnsafeIdentifiersBeforeQuery() {
    assertThrows(IllegalArgumentException.class, () -> service.nextId("users; DROP TABLE users", "id"));
    assertThrows(IllegalArgumentException.class,
        () -> LabSqlIdentifiers.profileColumns(java.util.Set.of("score; DROP TABLE users")));
    verifyNoInteractions(memberDao, labSessionDao);
  }
}
