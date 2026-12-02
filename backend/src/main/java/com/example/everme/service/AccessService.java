package com.example.everme.service;

import com.example.everme.dao.AccessGrantDao;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 소유자의 정보이용자 관리 화면에 필요한 이용자·그룹 목록을 조회한다.
@Service
@Profile("!clone-lab")
public class AccessService {
  // 한 번에 조회할 수 있는 최대 개수
  private static final int MAX_PAGE_SIZE = 100;

  private final AccessGrantDao grants;

  public AccessService(AccessGrantDao grants) {
    this.grants = grants;
  }

  // 소유자의 정보이용자 목록을 조회한다. 상태는 active·revoked·pending·rejected·expired 중 하나다.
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
