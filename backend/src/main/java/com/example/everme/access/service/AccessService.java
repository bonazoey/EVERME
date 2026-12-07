package com.example.everme.access.service;

import com.example.everme.exception.ApiException;
import com.example.everme.access.dao.AccessGrantDao;
import com.example.everme.access.dao.InvitationDao;
import com.example.everme.access.dto.AccessChangesRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 소유자의 정보이용자 관리 화면에 필요한 이용자·그룹 목록을 조회하고, 개인·그룹 등급 변경, 그룹 만들기·이름 변경·삭제, 그룹 이동,
// 화면에서 모은 변경사항 일괄 저장, 이용자 삭제를 처리한다.
@Service
@Profile("!clone-lab")
public class AccessService {
  // 한 번에 조회할 수 있는 최대 개수
  private static final int MAX_PAGE_SIZE = 100;
  // 그룹 이름 최대 글자 수(viewer_groups.name varchar(80))
  private static final int MAX_GROUP_NAME_LENGTH = 80;
  // 새 그룹의 기본 접근 범위
  private static final int DEFAULT_GROUP_LEVEL = 1;

  // 목록 행의 종류: 이용 권한(grant) 또는 수락 전 초대(invitation). 두 테이블의 id가 겹칠 수 있어 함께 받는다.
  private static final String KIND_GRANT = "grant";
  private static final String KIND_INVITATION = "invitation";

  private final AccessGrantDao grants;
  private final InvitationDao invitations;
  private final TransactionTemplate tx;

  public AccessService(AccessGrantDao grants, InvitationDao invitations, TransactionTemplate tx) {
    this.grants = grants;
    this.invitations = invitations;
    this.tx = tx;
  }

  // 정보이용자 한 명의 최대 접근 등급을 바꾼다. 그룹원은 그룹 접근 범위보다 높게 바꿀 수 없다.
  // 이용 중 권한은 다음 질문부터 바로 적용되고, 수락 전 초대는 수락할 때 바뀐 등급으로 권한이 생긴다.
  public Map<String, Object> updateMemberAccessLevel(String ownerEmail, String kind, Long id, Integer maxAccessLevel) {
    requireLevel(maxAccessLevel);
    boolean grant = KIND_GRANT.equals(kind);
    if (!grant && !KIND_INVITATION.equals(kind)) {
      throw ApiException.badRequest("변경 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
    }
    Integer groupLevel = grant ? grants.selectAccessGrantGroupLevel(id, ownerEmail) : invitations.selectInvitationGroupLevel(id, ownerEmail);
    if (groupLevel != null && maxAccessLevel > groupLevel) {
      throw ApiException.badRequest("그룹 접근 범위(L" + groupLevel + ")보다 높게 설정할 수 없어요.");
    }
    // 위 확인 뒤 그룹 범위가 낮아진 경우에도 SQL이 범위를 넘는 변경을 막아 0건이 된다.
    if (grant) {
      if (grants.updateAccessGrantLevel(id, ownerEmail, maxAccessLevel) == 0) {
        throw ApiException.conflict("이용 중인 정보이용자만 등급을 바꿀 수 있어요. 목록을 새로고침해 주세요.");
      }
    } else if (invitations.updateInvitationLevel(id, ownerEmail, maxAccessLevel) == 0) {
      throw ApiException.conflict("응답을 기다리는 초대만 등급을 바꿀 수 있어요. 목록을 새로고침해 주세요.");
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", id);
    result.put("kind", kind);
    result.put("maxAccessLevel", maxAccessLevel);
    result.put("accessLabel", "L" + maxAccessLevel);
    return result;
  }

  // 그룹 접근 범위를 바꾼다. 범위를 넘는 그룹원(이용 중 권한·응답 대기 초대)만 그룹 범위로 낮추고, 범위 안의 그룹원은 그대로 둔다.
  // 그룹 범위와 그룹원 등급이 어긋나지 않도록 한 트랜잭션에서 바꾼다.
  public Map<String, Object> updateGroupAccessLevel(String ownerEmail, Long groupId, Integer maxAccessLevel) {
    requireLevel(maxAccessLevel);
    int lowered = tx.execute(status -> applyGroupLevel(ownerEmail, groupId, maxAccessLevel));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", groupId);
    result.put("maxAccessLevel", maxAccessLevel);
    result.put("accessLabel", "L" + maxAccessLevel);
    result.put("loweredCount", lowered);
    return result;
  }

  // 트랜잭션 안에서 그룹 범위를 바꾸고 범위를 넘는 그룹원을 낮춘다. 낮춘 인원을 반환한다.
  private int applyGroupLevel(String ownerEmail, Long groupId, int maxAccessLevel) {
    if (grants.updateViewerGroupLevel(groupId, ownerEmail, maxAccessLevel) == 0) {
      throw groupNotFound();
    }
    return grants.updateAccessGrantLevelsOverGroup(groupId, ownerEmail, maxAccessLevel)
        + invitations.updateInvitationLevelsOverGroup(groupId, ownerEmail, maxAccessLevel);
  }

  // 화면에서 모아 둔 변경사항을 한 트랜잭션으로 저장한다. 하나라도 실패하면 아무것도 저장하지 않는다.
  // 순서: 그룹 삭제 → 그룹 추가·이름·범위 변경(범위를 넘는 그룹원은 범위로 낮춤) → 최종 그룹 이름 중복 확인 → 이용자 그룹·등급.
  // 이름 중복은 모든 변경 뒤의 최종 상태로 확인하므로 두 그룹의 이름을 맞바꿀 수 있다.
  // 이용자의 최종 등급은 최종 그룹 범위를 넘을 수 없다.
  public Map<String, Object> saveAccessChanges(String ownerEmail, AccessChangesRequest request) {
    List<Long> deletedGroupIds = request.getDeletedGroupIds() == null ? List.of() : request.getDeletedGroupIds();
    List<AccessChangesRequest.GroupChange> groupChanges = request.getGroups() == null ? List.of() : request.getGroups();
    List<AccessChangesRequest.MemberChange> memberChanges = request.getMembers() == null ? List.of() : request.getMembers();
    requireValidChanges(deletedGroupIds, groupChanges, memberChanges);
    Map<String, Long> createdIds = tx.execute(status -> {
      grants.lockViewerGroupNames(ownerEmail);
      for (Long groupId : deletedGroupIds) {
        releaseGroup(ownerEmail, groupId);
      }
      Map<String, Long> created = new LinkedHashMap<>();
      for (AccessChangesRequest.GroupChange change : groupChanges) {
        if (change.getId() == null) {
          int level = change.getMaxAccessLevel() == null ? DEFAULT_GROUP_LEVEL : change.getMaxAccessLevel();
          created.put(change.getTempId(), grants.insertViewerGroup(ownerEmail, requireGroupName(change.getName()), level));
          continue;
        }
        if (change.getName() != null && grants.updateViewerGroupName(change.getId(), ownerEmail, requireGroupName(change.getName())) == 0) {
          throw groupNotFound();
        }
        if (change.getMaxAccessLevel() != null) {
          applyGroupLevel(ownerEmail, change.getId(), change.getMaxAccessLevel());
        }
      }
      requireDistinctGroupNames(ownerEmail);
      for (AccessChangesRequest.MemberChange change : memberChanges) {
        updateMemberGroupAndLevel(ownerEmail, change, change.getGroupTempId() == null ? change.getGroupId() : created.get(change.getGroupTempId()));
      }
      return created;
    });
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("deletedGroupCount", deletedGroupIds.size());
    result.put("groupCount", groupChanges.size());
    result.put("memberCount", memberChanges.size());
    // 새 그룹의 화면 임시 ID → 저장된 그룹 ID
    result.put("createdGroupIds", createdIds);
    return result;
  }

  // DB에 손대기 전에 요청 형식을 확인한다. 새 그룹 임시 ID는 겹칠 수 없고, 이용자가 가리키는 새 그룹은 요청 안에 있어야 한다.
  private static void requireValidChanges(List<Long> deletedGroupIds, List<AccessChangesRequest.GroupChange> groupChanges,
      List<AccessChangesRequest.MemberChange> memberChanges) {
    for (Long groupId : deletedGroupIds) {
      if (groupId == null) throw ApiException.badRequest("삭제할 그룹 ID가 비어 있어요.");
    }
    Set<String> tempIds = new HashSet<>();
    for (AccessChangesRequest.GroupChange change : groupChanges) {
      if (change.getId() == null) {
        if (change.getTempId() == null || change.getTempId().isBlank() || !tempIds.add(change.getTempId())) {
          throw ApiException.badRequest("새 그룹의 임시 ID가 비었거나 겹쳐요.");
        }
        requireGroupName(change.getName());
      } else if (change.getName() != null) {
        requireGroupName(change.getName());
      }
      if (change.getMaxAccessLevel() != null) requireLevel(change.getMaxAccessLevel());
    }
    for (AccessChangesRequest.MemberChange change : memberChanges) {
      if (change.getId() == null) throw ApiException.badRequest("정보이용자 ID가 비어 있어요.");
      if (!KIND_GRANT.equals(change.getKind()) && !KIND_INVITATION.equals(change.getKind())) {
        throw ApiException.badRequest("변경 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
      }
      requireLevel(change.getMaxAccessLevel());
      if (change.getGroupTempId() != null && !tempIds.contains(change.getGroupTempId())) {
        throw ApiException.badRequest("저장 요청에 없는 새 그룹을 가리키고 있어요.");
      }
    }
  }

  // 변경 뒤 삭제되지 않은 그룹 이름이 겹치지 않는지(대소문자 무시) 확인한다.
  private void requireDistinctGroupNames(String ownerEmail) {
    Set<String> names = new HashSet<>();
    for (Map<String, Object> row : grants.selectAllGroupsForOwner(ownerEmail)) {
      String name = (String) row.get("name");
      if (!names.add(name.toLowerCase(Locale.ROOT))) {
        throw ApiException.conflict("이미 사용 중인 그룹 이름이에요: " + name);
      }
    }
  }

  // 이용자 한 명을 최종 그룹(groupId, null이면 그룹 없음)과 등급으로 바꾼다. 그룹 행을 잠가 범위를 확인한다.
  private void updateMemberGroupAndLevel(String ownerEmail, AccessChangesRequest.MemberChange change, Long groupId) {
    int level = change.getMaxAccessLevel();
    if (groupId != null) {
      Integer groupLevel = grants.selectViewerGroupLevelForShare(groupId, ownerEmail);
      if (groupLevel == null) throw groupNotFound();
      if (level > groupLevel) {
        throw ApiException.badRequest("그룹 접근 범위(L" + groupLevel + ")보다 높은 등급(L" + level + ")은 저장할 수 없어요.");
      }
    }
    int updated = KIND_GRANT.equals(change.getKind())
        ? grants.updateAccessGrantPlacement(change.getId(), ownerEmail, groupId, level)
        : invitations.updateInvitationPlacement(change.getId(), ownerEmail, groupId, level);
    if (updated == 0) {
      throw ApiException.conflict("그 사이 상태가 바뀐 정보이용자가 있어요. 목록을 새로고침해 주세요.");
    }
  }

  // 그룹을 만든다. 새 그룹의 접근 범위는 L1이다. 삭제되지 않은 그룹과 이름이 겹치면 만들지 않는다.
  public Map<String, Object> createGroup(String ownerEmail, String name) {
    String groupName = requireGroupName(name);
    Long id = tx.execute(status -> {
      grants.lockViewerGroupNames(ownerEmail);
      requireUnusedGroupName(ownerEmail, groupName, null);
      return grants.insertViewerGroup(ownerEmail, groupName, DEFAULT_GROUP_LEVEL);
    });
    return toGroup(grants.selectViewerGroup(id, ownerEmail));
  }

  // 그룹 이름을 바꾼다. 다른 그룹과 이름이 겹치면 바꾸지 않는다. 그룹 범위와 그룹원은 그대로다.
  public Map<String, Object> renameGroup(String ownerEmail, Long groupId, String name) {
    String groupName = requireGroupName(name);
    tx.executeWithoutResult(status -> {
      grants.lockViewerGroupNames(ownerEmail);
      requireUnusedGroupName(ownerEmail, groupName, groupId);
      if (grants.updateViewerGroupName(groupId, ownerEmail, groupName) == 0) {
        throw groupNotFound();
      }
    });
    return toGroup(grants.selectViewerGroup(groupId, ownerEmail));
  }

  // 그룹을 삭제한다. 그룹원(이용 중 권한)과 수락 전 초대는 미분류로 옮기고, 개인 등급과 클론 이용 권한은 그대로 둔다.
  // 수락 처리 중인 초대와 엇갈리지 않도록 초대를 먼저 정리한 뒤 권한을 정리한다.
  public Map<String, Object> deleteGroup(String ownerEmail, Long groupId) {
    tx.executeWithoutResult(status -> releaseGroup(ownerEmail, groupId));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", groupId);
    result.put("deleted", true);
    return result;
  }

  // 트랜잭션 안에서 그룹을 논리 삭제하고 그룹원·수락 전 초대를 미분류로 옮긴다.
  private void releaseGroup(String ownerEmail, Long groupId) {
    if (grants.deleteViewerGroup(groupId, ownerEmail) == 0) {
      throw groupNotFound();
    }
    invitations.updateInvitationsLeaveGroup(groupId, ownerEmail);
    grants.updateAccessGrantsLeaveGroup(groupId, ownerEmail);
  }

  // 정보이용자를 다른 그룹으로 옮기거나(groupId) 그룹에서 뺀다(null). 개인 등급은 바꾸지 않는다.
  // 개인 등급이 옮길 그룹의 접근 범위를 넘으면 옮기지 않는다(개인 등급 변경·그룹 초대와 같은 규칙).
  // 옮기는 동안 그룹 행을 잠가, 그 사이 그룹 범위를 낮추거나 그룹을 삭제해도 범위를 넘는 그룹원이 생기지 않는다.
  public Map<String, Object> moveMember(String ownerEmail, String kind, Long id, Long groupId) {
    boolean grant = KIND_GRANT.equals(kind);
    if (!grant && !KIND_INVITATION.equals(kind)) {
      throw ApiException.badRequest("이동 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
    }
    Integer level = tx.execute(status -> {
      Integer groupLevel = null;
      if (groupId != null) {
        groupLevel = grants.selectViewerGroupLevelForShare(groupId, ownerEmail);
        if (groupLevel == null) throw groupNotFound();
      }
      Integer current = grant ? grants.selectActiveGrantLevel(id, ownerEmail) : invitations.selectPendingInvitationLevel(id, ownerEmail);
      if (current == null) {
        throw ApiException.conflict(grant
            ? "이용 중인 정보이용자만 그룹을 옮길 수 있어요. 목록을 새로고침해 주세요."
            : "응답을 기다리는 초대만 그룹을 옮길 수 있어요. 목록을 새로고침해 주세요.");
      }
      if (groupLevel != null && current > groupLevel) {
        throw ApiException.badRequest("개인 등급(L" + current + ")이 그룹 접근 범위(L" + groupLevel
            + ")보다 높아 옮길 수 없어요. 개인 등급을 낮추거나 그룹 범위를 올린 뒤 옮겨 주세요.");
      }
      // 위 확인 뒤 개인 등급을 올린 경우에도 SQL이 범위를 넘는 이동을 막아 0건이 된다.
      int moved = grant
          ? grants.updateAccessGrantGroup(id, ownerEmail, groupId, groupLevel)
          : invitations.updateInvitationGroup(id, ownerEmail, groupId, groupLevel);
      if (moved == 0) {
        throw ApiException.conflict("그 사이 정보이용자 정보가 바뀌었어요. 목록을 새로고침해 주세요.");
      }
      return current;
    });
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", id);
    result.put("kind", kind);
    result.put("groupId", groupId);
    result.put("maxAccessLevel", level);
    result.put("accessLabel", "L" + level);
    return result;
  }

  // 그룹 이름은 앞뒤 공백을 빼고 1~80자다(viewer_groups.name varchar(80)).
  private static String requireGroupName(String name) {
    String groupName = name == null ? "" : name.strip();
    if (groupName.isEmpty()) {
      throw ApiException.badRequest("그룹 이름을 입력해 주세요.");
    }
    if (groupName.codePointCount(0, groupName.length()) > MAX_GROUP_NAME_LENGTH) {
      throw ApiException.badRequest("그룹 이름은 " + MAX_GROUP_NAME_LENGTH + "자까지 쓸 수 있어요.");
    }
    return groupName;
  }

  private void requireUnusedGroupName(String ownerEmail, String name, Long excludeId) {
    if (grants.existsViewerGroupName(ownerEmail, name, excludeId)) {
      throw ApiException.conflict("이미 사용 중인 그룹 이름이에요.");
    }
  }

  private static ApiException groupNotFound() {
    return new ApiException(404, "그룹을 찾을 수 없어요. 목록을 새로고침해 주세요.");
  }

  private static void requireLevel(Integer maxAccessLevel) {
    if (maxAccessLevel == null || maxAccessLevel < 1 || maxAccessLevel > 4) {
      throw ApiException.badRequest("접근 등급은 L1~L4 중에서 선택해 주세요.");
    }
  }

  // 정보이용자를 삭제한다. 이용 중 권한은 철회(revoked)해 바로 클론 이용을 막고, 응답 전 초대는 취소(cancelled)한다.
  public Map<String, Object> revokeMemberAccess(String ownerEmail, String kind, Long id) {
    String status;
    if (KIND_GRANT.equals(kind)) {
      if (grants.deleteAccessGrant(id, ownerEmail) == 0) {
        throw ApiException.conflict("이미 삭제됐거나 이용 중이 아닌 정보이용자예요. 목록을 새로고침해 주세요.");
      }
      status = "revoked";
    } else if (KIND_INVITATION.equals(kind)) {
      if (invitations.deleteInvitation(id, ownerEmail) == 0) {
        throw ApiException.conflict("이미 삭제됐거나 수락된 초대예요. 목록을 새로고침해 주세요.");
      }
      status = "cancelled";
    } else {
      throw ApiException.badRequest("삭제 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", id);
    result.put("kind", kind);
    result.put("status", status);
    return result;
  }

  // 소유자의 정보이용자 목록을 조회한다. 상태는 active·pending·rejected·expired 중 하나다. 삭제(철회)한 이용자는 포함하지 않는다.
  public Map<String, Object> getMembers(String ownerEmail, int page, int size) {
    List<Object> items = new ArrayList<>();
    for (Map<String, Object> row : grants.selectAllMembersForOwner(ownerEmail)) {
      Map<String, Object> member = new LinkedHashMap<>();
      Number level = (Number) row.get("max_access_level");
      Number group = (Number) row.get("group_id");
      member.put("id", ((Number) row.get("id")).longValue());
      // grant(이용 권한) 또는 invitation(아직 수락되지 않은 초대). 이후 등급 변경·삭제 API가 대상 종류를 구분하는 데 쓴다.
      member.put("kind", row.get("kind"));
      member.put("email", row.get("email"));
      member.put("name", row.get("name"));
      member.put("groupId", group == null ? null : group.longValue());
      member.put("maxAccessLevel", level.intValue());
      member.put("accessLabel", "L" + level.intValue());
      member.put("status", row.get("status"));
      member.put("changedAt", row.get("changed_at"));
      items.add(member);
    }
    return page(items, page, size);
  }

  // 소유자가 만든 정보이용자 그룹 목록을 조회한다.
  public Map<String, Object> getGroups(String ownerEmail, int page, int size) {
    List<Object> items = new ArrayList<>();
    for (Map<String, Object> row : grants.selectAllGroupsForOwner(ownerEmail)) {
      items.add(toGroup(row));
    }
    return page(items, page, size);
  }

  // 그룹 행을 화면 응답 형식으로 바꾼다.
  private static Map<String, Object> toGroup(Map<String, Object> row) {
    Map<String, Object> group = new LinkedHashMap<>();
    group.put("id", ((Number) row.get("id")).longValue());
    group.put("name", row.get("name"));
    // 그룹 접근 범위: 그룹원의 개인 등급은 이 값을 넘을 수 없다.
    group.put("maxAccessLevel", ((Number) row.get("max_access_level")).intValue());
    group.put("createdAt", row.get("created_at"));
    return group;
  }

  // 소유자 한 명의 이용자·그룹 수는 많지 않아 전체를 조회한 뒤 요청한 쪽만 잘라 반환한다.
  private static Map<String, Object> page(List<Object> all, int page, int size) {
    int safePage = Math.max(page, 0);
    int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    int from = Math.min((int) Math.min((long) safePage * safeSize, all.size()), all.size());
    int to = Math.min(from + safeSize, all.size());
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("items", new ArrayList<>(all.subList(from, to)));
    result.put("page", safePage);
    result.put("size", safeSize);
    result.put("total", all.size());
    return result;
  }
}
