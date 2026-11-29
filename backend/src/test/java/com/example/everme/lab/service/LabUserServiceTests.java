package com.example.everme.lab.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import org.junit.jupiter.api.Test;
import com.example.everme.lab.dao.LabDao;
import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabSqlIdentifiers;

class LabUserServiceTests {
  private final LabDao dao = mock(LabDao.class);
  private final LabUserService service = new LabUserService(dao);

  @Test
  void combinesRunWithoutMutatingDatabaseRow() {
    Map<String, Object> row = Map.of("id", 1L);
    when(dao.selectUser(1L)).thenReturn(row);
    assertEquals("{}", service.requireUser(1L).get("run_state"));
    assertNull(row.get("run_state"));
    when(dao.selectUserForUpdate(1L)).thenReturn(row);
    when(dao.selectLatestRun(1L)).thenReturn("{\"status\":\"running\"}");
    assertEquals("{\"status\":\"running\"}", service.lockUser(1L).get("run_state"));
  }

  @Test
  void rejectsMissingRecords() {
    when(dao.selectUser(1L)).thenReturn(null);
    when(dao.selectOwnerSession(1L, 2L)).thenReturn(null);
    when(dao.selectUserForUpdate(1L)).thenReturn(null);
    assertThrows(LabException.class, () -> service.requireUser(1L));
    assertThrows(LabException.class, () -> service.requireBatch(1L, 2L));
    assertNull(service.lockUser(1L));
  }

  @Test
  void rejectsUnsafeIdentifiersBeforeQuery() {
    assertThrows(IllegalArgumentException.class, () -> service.nextId("users; DROP TABLE users", "id"));
    assertThrows(IllegalArgumentException.class,
        () -> LabSqlIdentifiers.profileColumns(java.util.Set.of("score; DROP TABLE users")));
    verifyNoInteractions(dao);
  }
}
