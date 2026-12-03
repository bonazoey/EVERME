package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.everme.dao.AccessGrantDao;
import com.example.everme.dao.InvitationDao;
import com.example.everme.dto.AccessChangesRequest;
import com.example.everme.exception.ApiException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

// 그룹 접근 범위가 그룹원 개인 등급의 상한으로 지켜지는지, 그룹 만들기·이름 변경·삭제·이동 규칙을 확인한다.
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
    // executeWithoutResult는 execute를 부르는 기본 메서드라 실제 구현을 그대로 쓴다.
    doCallRealMethod().when(tx).executeWithoutResult(any());
    service = new AccessService(grants, invitations, tx);
  }

  @Test
  void createGroupTrimsNameAndReturnsNewGroup() {
    when(grants.insertViewerGroup("owner", "가족", 1)).thenReturn(11L);
    when(grants.selectViewerGroup(11L, "owner")).thenReturn(Map.of("id", 11L, "name", "가족", "max_access_level", 1, "created_at", "t"));
    Map<String, Object> group = service.createGroup("owner", "  가족  ");
    assertEquals(11L, group.get("id"));
    assertEquals(1, group.get("maxAccessLevel"));
    verify(grants).lockViewerGroupNames("owner");
  }

  @Test
  void createGroupRejectsBlankLongOrDuplicateName() {
    assertEquals(400, assertThrows(ApiException.class, () -> service.createGroup("owner", "   ")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.createGroup("owner", "가".repeat(81))).status());
    when(grants.existsViewerGroupName("owner", "친구", null)).thenReturn(true);
    assertEquals(409, assertThrows(ApiException.class, () -> service.createGroup("owner", "친구")).status());
    verify(grants, never()).insertViewerGroup(anyString(), anyString(), anyInt());
  }

  // 일괄 저장 요청을 만드는 도우미
  private static AccessChangesRequest.GroupChange groupChange(Long id, String tempId, String name, Integer level) {
    AccessChangesRequest.GroupChange change = new AccessChangesRequest.GroupChange();
    change.setId(id);
    change.setTempId(tempId);
    change.setName(name);
    change.setMaxAccessLevel(level);
    return change;
  }

  private static AccessChangesRequest.MemberChange memberChange(Long id, String kind, Long groupId, String groupTempId, Integer level) {
    AccessChangesRequest.MemberChange change = new AccessChangesRequest.MemberChange();
    change.setId(id);
    change.setKind(kind);
    change.setGroupId(groupId);
    change.setGroupTempId(groupTempId);
    change.setMaxAccessLevel(level);
    return change;
  }

  @Test
  void saveChangesAppliesGroupsBeforeMembersAndResolvesNewGroup() {
    AccessChangesRequest request = new AccessChangesRequest();
    request.setDeletedGroupIds(List.of(4L));
    request.setGroups(List.of(groupChange(null, "new-1", " 동료 ", 2), groupChange(3L, null, "가족2", 2)));
    request.setMembers(List.of(memberChange(7L, "grant", null, "new-1", 2), memberChange(12L, "invitation", 3L, null, 1)));
    when(grants.deleteViewerGroup(4L, "owner")).thenReturn(1);
    when(grants.insertViewerGroup("owner", "동료", 2)).thenReturn(11L);
    when(grants.updateViewerGroupName(3L, "owner", "가족2")).thenReturn(1);
    when(grants.updateViewerGroupLevel(3L, "owner", 2)).thenReturn(1);
    when(grants.selectAllGroupsForOwner("owner")).thenReturn(List.of(Map.of("id", 3L, "name", "가족2"), Map.of("id", 11L, "name", "동료")));
    when(grants.selectViewerGroupLevelForShare(11L, "owner")).thenReturn(2);
    when(grants.selectViewerGroupLevelForShare(3L, "owner")).thenReturn(2);
    when(grants.updateAccessGrantPlacement(7L, "owner", 11L, 2)).thenReturn(1);
    when(invitations.updateInvitationPlacement(12L, "owner", 3L, 1)).thenReturn(1);

    Map<String, Object> result = service.saveChanges("owner", request);
    assertEquals(Map.of("new-1", 11L), result.get("createdGroupIds"));
    InOrder order = inOrder(grants, invitations);
    order.verify(grants).lockViewerGroupNames("owner");
    order.verify(grants).deleteViewerGroup(4L, "owner");
    order.verify(invitations).updateInvitationsLeaveGroup(4L, "owner");
    order.verify(grants).updateAccessGrantsLeaveGroup(4L, "owner");
    order.verify(grants).insertViewerGroup("owner", "동료", 2);
    order.verify(grants).updateViewerGroupName(3L, "owner", "가족2");
    order.verify(grants).updateViewerGroupLevel(3L, "owner", 2);
    order.verify(grants).selectAllGroupsForOwner("owner");
    order.verify(grants).updateAccessGrantPlacement(7L, "owner", 11L, 2);
    order.verify(invitations).updateInvitationPlacement(12L, "owner", 3L, 1);
  }

  @Test
  void saveChangesRejectsMemberAboveFinalGroupLevel() {
    AccessChangesRequest request = new AccessChangesRequest();
    request.setMembers(List.of(memberChange(7L, "grant", 3L, null, 3)));
    when(grants.selectAllGroupsForOwner("owner")).thenReturn(List.of());
    when(grants.selectViewerGroupLevelForShare(3L, "owner")).thenReturn(2);
    assertEquals(400, assertThrows(ApiException.class, () -> service.saveChanges("owner", request)).status());
    verify(grants, never()).updateAccessGrantPlacement(anyLong(), anyString(), any(), anyInt());
  }

  @Test
  void saveChangesRejectsDuplicateFinalNamesButAllowsSwap() {
    AccessChangesRequest swap = new AccessChangesRequest();
    swap.setGroups(List.of(groupChange(3L, null, "친구", null), groupChange(4L, null, "가족", null)));
    when(grants.updateViewerGroupName(anyLong(), anyString(), anyString())).thenReturn(1);
    when(grants.selectAllGroupsForOwner("owner")).thenReturn(List.of(Map.of("id", 3L, "name", "친구"), Map.of("id", 4L, "name", "가족")));
    assertEquals(2, service.saveChanges("owner", swap).get("groupCount"));

    AccessChangesRequest duplicate = new AccessChangesRequest();
    duplicate.setGroups(List.of(groupChange(null, "new-1", "Family", null)));
    when(grants.insertViewerGroup("owner", "Family", 1)).thenReturn(12L);
    when(grants.selectAllGroupsForOwner("owner")).thenReturn(List.of(Map.of("id", 3L, "name", "family"), Map.of("id", 12L, "name", "Family")));
    assertEquals(409, assertThrows(ApiException.class, () -> service.saveChanges("owner", duplicate)).status());
  }

  @Test
  void saveChangesValidatesRequestBeforeTouchingDatabase() {
    AccessChangesRequest unknownGroup = new AccessChangesRequest();
    unknownGroup.setMembers(List.of(memberChange(7L, "grant", null, "new-9", 1)));
    assertEquals(400, assertThrows(ApiException.class, () -> service.saveChanges("owner", unknownGroup)).status());

    AccessChangesRequest badLevel = new AccessChangesRequest();
    badLevel.setMembers(List.of(memberChange(7L, "grant", null, null, 5)));
    assertEquals(400, assertThrows(ApiException.class, () -> service.saveChanges("owner", badLevel)).status());

    AccessChangesRequest duplicateTemp = new AccessChangesRequest();
    duplicateTemp.setGroups(List.of(groupChange(null, "new-1", "가", null), groupChange(null, "new-1", "나", null)));
    assertEquals(400, assertThrows(ApiException.class, () -> service.saveChanges("owner", duplicateTemp)).status());

    verify(grants, never()).lockViewerGroupNames(anyString());
  }

  @Test
  void saveChangesStopsWhenMemberChangedMeanwhile() {
    AccessChangesRequest request = new AccessChangesRequest();
    request.setMembers(List.of(memberChange(7L, "grant", null, null, 2)));
    when(grants.selectAllGroupsForOwner("owner")).thenReturn(List.of());
    when(grants.updateAccessGrantPlacement(7L, "owner", null, 2)).thenReturn(0);
    assertEquals(409, assertThrows(ApiException.class, () -> service.saveChanges("owner", request)).status());
  }

  @Test
  void renameChecksOtherGroupsAndMissingGroup() {
    when(grants.existsViewerGroupName("owner", "친구", 3L)).thenReturn(true);
    assertEquals(409, assertThrows(ApiException.class, () -> service.renameGroup("owner", 3L, "친구")).status());
    verify(grants, never()).updateViewerGroupName(anyLong(), anyString(), anyString());

    when(grants.updateViewerGroupName(9L, "owner", "동료")).thenReturn(0);
    assertEquals(404, assertThrows(ApiException.class, () -> service.renameGroup("owner", 9L, "동료")).status());
  }

  @Test
  void deleteGroupReleasesInvitationsBeforeGrants() {
    when(grants.deleteViewerGroup(3L, "owner")).thenReturn(1);
    assertEquals(true, service.deleteGroup("owner", 3L).get("deleted"));
    InOrder order = inOrder(grants, invitations);
    order.verify(grants).deleteViewerGroup(3L, "owner");
    order.verify(invitations).updateInvitationsLeaveGroup(3L, "owner");
    order.verify(grants).updateAccessGrantsLeaveGroup(3L, "owner");
  }

  @Test
  void deleteMissingGroupReleasesNobody() {
    when(grants.deleteViewerGroup(9L, "owner")).thenReturn(0);
    assertEquals(404, assertThrows(ApiException.class, () -> service.deleteGroup("owner", 9L)).status());
    verify(invitations, never()).updateInvitationsLeaveGroup(anyLong(), anyString());
    verify(grants, never()).updateAccessGrantsLeaveGroup(anyLong(), anyString());
  }

  @Test
  void moveRejectsMemberAboveGroupLevel() {
    when(grants.selectViewerGroupLevelForShare(3L, "owner")).thenReturn(1);
    when(grants.selectActiveGrantLevel(7L, "owner")).thenReturn(3);
    ApiException error = assertThrows(ApiException.class, () -> service.moveMember("owner", "grant", 7L, 3L));
    assertEquals(400, error.status());
    verify(grants, never()).updateAccessGrantGroup(anyLong(), anyString(), any(), any());
  }

  @Test
  void moveWithinGroupLevelKeepsPersonalLevel() {
    when(grants.selectViewerGroupLevelForShare(3L, "owner")).thenReturn(3);
    when(invitations.selectPendingInvitationLevel(5L, "owner")).thenReturn(2);
    when(invitations.updateInvitationGroup(5L, "owner", 3L, 3)).thenReturn(1);
    Map<String, Object> result = service.moveMember("owner", "invitation", 5L, 3L);
    assertEquals(3L, result.get("groupId"));
    assertEquals(2, result.get("maxAccessLevel"));
  }

  @Test
  void moveOutOfGroupNeedsNoGroupLock() {
    when(grants.selectActiveGrantLevel(7L, "owner")).thenReturn(4);
    when(grants.updateAccessGrantGroup(7L, "owner", null, null)).thenReturn(1);
    assertEquals(4, service.moveMember("owner", "grant", 7L, null).get("maxAccessLevel"));
    verify(grants, never()).selectViewerGroupLevelForShare(anyLong(), anyString());
  }

  @Test
  void moveRejectsMissingGroupInactiveMemberAndRace() {
    when(grants.selectViewerGroupLevelForShare(9L, "owner")).thenReturn(null);
    assertEquals(404, assertThrows(ApiException.class, () -> service.moveMember("owner", "grant", 7L, 9L)).status());

    when(invitations.selectPendingInvitationLevel(5L, "owner")).thenReturn(null);
    assertEquals(409, assertThrows(ApiException.class, () -> service.moveMember("owner", "invitation", 5L, null)).status());

    // 확인 뒤 개인 등급이 올라가 SQL 조건에 걸리면 0건이 되어 409로 알린다.
    when(grants.selectActiveGrantLevel(8L, "owner")).thenReturn(1);
    when(grants.updateAccessGrantGroup(8L, "owner", null, null)).thenReturn(0);
    assertEquals(409, assertThrows(ApiException.class, () -> service.moveMember("owner", "grant", 8L, null)).status());

    assertEquals(400, assertThrows(ApiException.class, () -> service.moveMember("owner", "member", 8L, null)).status());
    verify(invitations, never()).updateInvitationGroup(anyLong(), anyString(), isNull(), isNull());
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
