package com.example.everme.service;

import com.example.everme.common.JsonUtils;
import com.example.everme.dao.EvidenceDao;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 대변인 답변의 소유자 원문 근거에 같은 대화방의 바로 앞·뒤 원문을 붙인다.
// 검색에 걸린 원문만으로는 "거기", "그 선생님"처럼 앞뒤 대화를 봐야 뜻이 통하는 경우가 있어 문맥을 함께 준다.
// 앞뒤 원문도 소유자 기록이므로 같은 접근 등급 기준을 적용하고, 답변이 인용할 수 있도록 자기 id를 유지한다.
@Service
@Profile("!clone-lab")
public class NeighborContextService {
  private final EvidenceDao evidenceDao;

  public NeighborContextService(EvidenceDao evidenceDao) {
    this.evidenceDao = evidenceDao;
  }

  // 기준 원문 id별 앞뒤 원문 목록을 돌려준다. 각 항목: id, position(before/after), content, sessionId
  // seen에 있는 id(이미 근거로 제공한 원문)는 다시 싣지 않고, 새로 실은 앞뒤 원문 id는 seen에 추가한다.
  public Map<String, List<Map<String, Object>>> neighbors(String ownerEmail, List<String> anchorIds, int maxAccessLevel, Set<String> seen) {
    Map<String, List<Map<String, Object>>> result = new LinkedHashMap<String, List<Map<String, Object>>>();
    List<Long> ids = new ArrayList<Long>();
    for (String anchorId : anchorIds) {
      try {
        ids.add(Long.valueOf(anchorId));
      } catch (NumberFormatException notMessageId) {
        // 장기 기억(memory:) 등 원문 id가 아닌 근거는 앞뒤 문맥이 없다.
      }
    }
    if (ids.isEmpty()) return result;
    for (Map<String, Object> row : evidenceDao.selectAllNeighborOwnerRecords(ownerEmail, ids, maxAccessLevel)) {
      String id = String.valueOf(row.get("id"));
      if (!seen.add(id)) continue;
      Map<String, Object> neighbor = JsonUtils.object();
      neighbor.put("id", id);
      neighbor.put("position", JsonUtils.text(row.get("position")));
      neighbor.put("content", JsonUtils.text(row.get("user_text")));
      neighbor.put("sessionId", String.valueOf(row.get("session_id")));
      String anchorId = String.valueOf(row.get("anchor_id"));
      List<Map<String, Object>> list = result.get(anchorId);
      if (list == null) {
        list = new ArrayList<Map<String, Object>>();
        result.put(anchorId, list);
      }
      list.add(neighbor);
    }
    return result;
  }
}
