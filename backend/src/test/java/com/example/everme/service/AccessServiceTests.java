package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.everme.dao.AccessGrantDao;
import com.example.everme.dao.InvitationDao;
import com.example.everme.exception.ApiException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

// 그룹 접근 범위가 그룹원 개인 등급의 상한으로 지켜지는지 확인한다.
class AccessServiceTests {
  private AccessGrantDao grants;
  private InvitationDao invitations;
  private AccessService service;

  @BeforeEach
  void setup() {
    grants = mock(AccessGrantDao.class);
    invitations = mock(InvitationDao.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    when(tx.execute(any())).thenAnswer(call ->
        ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(mock(TransactionStatus.class)));
    service = new AccessService(grants, invitations, tx);
  }

  @Test
  void rejectsMemberLevelAboveGroupLevel() {
    when(grants.selectAccessGrantGroupLevel(7L, "owner")).thenReturn(2);
    ApiException error = assertThrows(ApiException.class, () -> service.changeAccess("owner", "grant", 7L, 3));
    assertEquals(400, error.status());
    verify(grants, never()).updateAccessGrantLevel(anyLong(), anyString(), anyInt());
  }

  @Test
  void rejectsInvitationLevelAboveGroupLevel() {
    when(invitations.selectInvitationGroupLevel(5L, "owner")).thenReturn(1);
    ApiException error = assertThrows(ApiException.class, () -> service.changeAccess("owner", "invitation", 5L, 2));
    assertEquals(400, error.status());
    verify(invitations, never()).updateInvitationLevel(anyLong(), anyString(), anyInt());
  }

  @Test
  void allowsMemberLevelWithinGroupOrWithoutGroup() {
    when(grants.selectAccessGrantGroupLevel(7L, "owner")).thenReturn(3);
    when(grants.updateAccessGrantLevel(7L, "owner", 3)).thenReturn(1);
    assertEquals(3, service.changeAccess("owner", "grant", 7L, 3).get("maxAccessLevel"));

    when(grants.selectAccessGrantGroupLevel(8L, "owner")).thenReturn(null);
    when(grants.updateAccessGrantLevel(8L, "owner", 4)).thenReturn(1);
    assertEquals(4, service.changeAccess("owner", "grant", 8L, 4).get("maxAccessLevel"));
  }

  @Test
  void groupLevelLowersOnlyMembersAboveIt() {
    when(grants.updateViewerGroupLevel(3L, "owner", 2)).thenReturn(1);
    when(grants.updateAccessGrantLevelsOverGroup(3L, "owner", 2)).thenReturn(2);
    when(invitations.updateInvitationLevelsOverGroup(3L, "owner", 2)).thenReturn(1);
    Map<String, Object> result = service.changeGroupAccess("owner", 3L, 2);
    assertEquals(2, result.get("maxAccessLevel"));
    assertEquals(3, result.get("loweredCount"));
  }

  @Test
  void missingGroupIsNotFoundAndLowersNobody() {
    when(grants.updateViewerGroupLevel(9L, "owner", 2)).thenReturn(0);
    ApiException error = assertThrows(ApiException.class, () -> service.changeGroupAccess("owner", 9L, 2));
    assertEquals(404, error.status());
    verify(grants, never()).updateAccessGrantLevelsOverGroup(anyLong(), anyString(), anyInt());
    verify(invitations, never()).updateInvitationLevelsOverGroup(anyLong(), anyString(), anyInt());
  }

  @Test
  void rejectsLevelOutsideOneToFour() {
    assertEquals(400, assertThrows(ApiException.class, () -> service.changeGroupAccess("owner", 3L, 5)).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.changeAccess("owner", "grant", 7L, 0)).status());
  }
}
