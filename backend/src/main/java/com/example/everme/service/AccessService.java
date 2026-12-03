package com.example.everme.service;

import com.example.everme.exception.ApiException;
import com.example.everme.dao.AccessGrantDao;
import com.example.everme.dao.InvitationDao;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 소유자의 정보이용자 관리 화면에 필요한 이용자·그룹 목록을 조회하고, 개인·그룹 등급 변경과 삭제를 처리한다.
@Service
@Profile("!clone-lab")
public class AccessService {
  // 한 번에 조회할 수 있는 최대 개수
  private static final int MAX_PAGE_SIZE = 100;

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
  public Map<String, Object> changeAccess(String ownerEmail, String kind, Long id, Integer maxAccessLevel) {
    requireLevel(maxAccessLevel);
    boolean grant = KIND_GRANT.equals(kind);
    if (!grant && !KIND_INVITATION.equals(kind)) {
      throw ApiException.bad("변경 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
    }
    Integer groupLevel = grant ? grants.selectAccessGrantGroupLevel(id, ownerEmail) : invitations.selectInvitationGroupLevel(id, ownerEmail);
    if (groupLevel != null && maxAccessLevel > groupLevel) {
      throw ApiException.bad("그룹 접근 범위(L" + groupLevel + ")보다 높게 설정할 수 없어요.");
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
  public Map<String, Object> changeGroupAccess(String ownerEmail, Long groupId, Integer maxAccessLevel) {
    requireLevel(maxAccessLevel);
    int lowered = tx.execute(status -> {
      if (grants.updateViewerGroupLevel(groupId, ownerEmail, maxAccessLevel) == 0) {
        throw new ApiException(404, "그룹을 찾을 수 없어요. 목록을 새로고침해 주세요.");
      }
      return grants.updateAccessGrantLevelsOverGroup(groupId, ownerEmail, maxAccessLevel)
          + invitations.updateInvitationLevelsOverGroup(groupId, ownerEmail, maxAccessLevel);
    });
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", groupId);
    result.put("maxAccessLevel", maxAccessLevel);
    result.put("accessLabel", "L" + maxAccessLevel);
    result.put("loweredCount", lowered);
    return result;
  }

  private static void requireLevel(Integer maxAccessLevel) {
    if (maxAccessLevel == null || maxAccessLevel < 1 || maxAccessLevel > 4) {
      throw ApiException.bad("접근 등급은 L1~L4 중에서 선택해 주세요.");
    }
  }

  // 정보이용자를 삭제한다. 이용 중 권한은 철회(revoked)해 바로 클론 이용을 막고, 응답 전 초대는 취소(cancelled)한다.
  public Map<String, Object> revoke(String ownerEmail, String kind, Long id) {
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
      throw ApiException.bad("삭제 대상 종류(grant 또는 invitation)가 올바르지 않습니다.");
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", id);
    result.put("kind", kind);
    result.put("status", status);
    return result;
  }

  // 소유자의 정보이용자 목록을 조회한다. 상태는 active·pending·rejected·expired 중 하나다. 삭제(철회)한 이용자는 포함하지 않는다.
  public Map<String, Object> members(String ownerEmail, int page, int size) {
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
  public Map<String, Object> groups(String ownerEmail, int page, int size) {
    List<Object> items = new ArrayList<>();
    for (Map<String, Object> row : grants.selectAllGroupsForOwner(ownerEmail)) {
      Map<String, Object> group = new LinkedHashMap<>();
      group.put("id", ((Number) row.get("id")).longValue());
      group.put("name", row.get("name"));
      // 그룹 접근 범위: 그룹원의 개인 등급은 이 값을 넘을 수 없다.
      group.put("maxAccessLevel", ((Number) row.get("max_access_level")).intValue());
      group.put("createdAt", row.get("created_at"));
      items.add(group);
    }
    return page(items, page, size);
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
