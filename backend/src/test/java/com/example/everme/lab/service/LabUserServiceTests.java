package com.example.everme.lab.service;

import com.example.everme.lab.dao.LabUserDao;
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

class LabUserServiceTests {
  private final LabUserDao labUserDao = mock(LabUserDao.class);
  private final LabSessionDao labSessionDao = mock(LabSessionDao.class);
  private final LabUserService service = new LabUserService(labUserDao, labSessionDao, null, null, null, null, null, null);

  @Test
  void queriesUserWithoutAddingRunState() {
    Map<String, Object> row = Map.of("id", 1L);
    when(labUserDao.selectUser(1L)).thenReturn(row);
    assertNull(service.requireUser(1L).get("run_state"));
    assertNull(row.get("run_state"));
    when(labUserDao.selectUserForUpdate(1L)).thenReturn(row);
    assertEquals(row, service.lockUser(1L));
  }

  @Test
  void rejectsMissingRecords() {
    when(labUserDao.selectUser(1L)).thenReturn(null);
    when(labSessionDao.selectOwnerSession(1L, 2L)).thenReturn(null);
    when(labUserDao.selectUserForUpdate(1L)).thenReturn(null);
    assertThrows(LabException.class, () -> service.requireUser(1L));
    assertThrows(LabException.class, () -> service.requireBatch(1L, 2L));
    assertNull(service.lockUser(1L));
  }

  @Test
  void rejectsUnsafeIdentifiersBeforeQuery() {
    assertThrows(IllegalArgumentException.class, () -> service.nextId("users; DROP TABLE users", "id"));
    assertThrows(IllegalArgumentException.class,
        () -> LabSqlIdentifiers.profileColumns(java.util.Set.of("score; DROP TABLE users")));
    verifyNoInteractions(labUserDao, labSessionDao);
  }
}
