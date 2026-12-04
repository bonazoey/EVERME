package com.example.everme.service;

import com.example.everme.common.JsonUtils;
import com.example.everme.dao.EvidenceDao;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 대변인 답변의 소유자 원문 근거에 같은 대화방의 바로 앞·뒤 원문과, 그 원문을 이끌어 낸 직전 AI 질문을 붙인다.
// 검색에 걸린 원문만으로는 "거기", "그 선생님"처럼 앞뒤 대화를 봐야 뜻이 통하는 경우가 있어 문맥을 함께 준다.
// 앞뒤 원문도 소유자 기록이므로 같은 접근 등급 기준을 적용하고, 답변이 인용할 수 있도록 자기 id를 유지한다.
@Service
@Profile("!clone-lab")
public class NeighborContextService {
  // 직전 AI 질문으로 넘기는 최대 글자 수
  private static final int MAX_QUESTION_LENGTH = 120;
  // 장기기억에 붙이는 뒤따르는 소유자 대답 최대 수
  private static final int MAX_FOLLOWING_TURNS = 2;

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

  // 기준 원문 id(소유자 대화 메시지 id)마다 그 원문을 이끌어 낸 직전 대화를 돌려준다. 숫자가 아닌 id는 건너뛴다.
  // 소유자 대화는 AI가 묻고 소유자가 짧게 답하는 경우가 많아("장송의 프리렌"), 직전 질문 없이는 단순 언급인지 좋아한다는 답인지 알 수 없다.
  // 각 값: askedBefore(직전 AI 답의 마지막 질문 한 문장, 소유자 발언 아님·인용 불가, 질문 문장이 없으면 없음),
  //        previousAnswer(직전 소유자 발언 {id, type, content, sessionId}. 장기기억으로 보관됐으면 memory: id·MEMORY, 아니면 원문 id·SESSION_RAG).
  // 바로 앞 행이 삭제됐거나 허용 등급을 넘으면 값이 없다(더 앞 행으로 건너뛰지 않음).
  public Map<String, Map<String, Object>> precedingTurns(String ownerEmail, Collection<String> anchorIds, int maxAccessLevel) {
    Map<String, Map<String, Object>> result = new LinkedHashMap<String, Map<String, Object>>();
    List<Long> ids = new ArrayList<Long>();
    for (String anchorId : anchorIds) {
      try {
        ids.add(Long.valueOf(anchorId));
      } catch (NumberFormatException notMessageId) {
        // 원문 id가 아닌 근거(memory: 등)는 호출하는 쪽이 원문 id로 바꿔 넘긴다.
      }
    }
    if (ids.isEmpty()) return result;
    for (Map<String, Object> row : evidenceDao.selectAllPrecedingOwnerTurns(ownerEmail, ids, maxAccessLevel)) {
      Map<String, Object> turn = JsonUtils.object();
      String question = lastQuestion(JsonUtils.text(row.get("assistant_text")));
      if (question != null) turn.put("askedBefore", question);
      String previousText = JsonUtils.text(row.get("user_text")).strip();
      if (!previousText.isEmpty()) {
        Map<String, Object> previous = JsonUtils.object();
        boolean archived = row.get("memory_id") != null;
        previous.put("id", archived ? "memory:" + row.get("memory_id") : String.valueOf(row.get("id")));
        previous.put("type", archived ? "MEMORY" : "SESSION_RAG");
        previous.put("content", previousText);
        previous.put("sessionId", String.valueOf(row.get("session_id")));
        turn.put("previousAnswer", previous);
      }
      if (!turn.isEmpty()) result.put(String.valueOf(row.get("anchor_id")), turn);
    }
    return result;
  }

  // 기준 원문 id(소유자 대화 메시지 id)마다 같은 대화방에서 그 뒤에 이어진 소유자 대답을 최대 MAX_FOLLOWING_TURNS개 돌려준다.
  // 장기기억은 짧은 대답 하나씩 검색되므로, 주제를 꺼낸 발언("난 애니메이션이 좋아")만 찾고 뒤의 구체적인 대답("장송의 프리렌")은 못 찾는 경우가 많다.
  // 각 항목: {id, type, content, sessionId, askedBefore}. id·type은 장기기억으로 보관됐으면 memory: id·MEMORY, 아니면 원문 id·SESSION_RAG이다.
  // 삭제됐거나 허용 등급을 넘거나(미분류 포함, L4 제외) 빈 행을 만나면 거기서 멈춘다(건너뛰어 더 뒤를 붙이지 않음).
  public Map<String, List<Map<String, Object>>> followingTurns(String ownerEmail, Collection<String> anchorIds, int maxAccessLevel) {
    Map<String, List<Map<String, Object>>> result = new LinkedHashMap<String, List<Map<String, Object>>>();
    List<Long> ids = new ArrayList<Long>();
    for (String anchorId : anchorIds) {
      try {
        ids.add(Long.valueOf(anchorId));
      } catch (NumberFormatException notMessageId) {
        // 원문 id가 아닌 근거는 건너뛴다.
      }
    }
    if (ids.isEmpty()) return result;
    Set<String> stopped = new HashSet<String>();
    Map<String, String> previousAssistant = new LinkedHashMap<String, String>();
    for (Map<String, Object> row : evidenceDao.selectAllFollowingOwnerTurns(ownerEmail, ids, MAX_FOLLOWING_TURNS)) {
      String anchorId = String.valueOf(row.get("anchor_id"));
      if (stopped.contains(anchorId)) continue;
      // 첫 뒤 행의 질문은 기준 원문의 AI 답에, 그다음은 바로 앞 뒤 행의 AI 답에 있다.
      String asked = previousAssistant.containsKey(anchorId) ? previousAssistant.get(anchorId) : JsonUtils.text(row.get("anchor_assistant_text"));
      String text = JsonUtils.text(row.get("user_text")).strip();
      if (row.get("deleted_at") != null || text.isEmpty() || !levelAllowed(row.get("access_level"), maxAccessLevel)) {
        stopped.add(anchorId);
        continue;
      }
      Map<String, Object> next = JsonUtils.object();
      boolean archived = row.get("memory_id") != null;
      next.put("id", archived ? "memory:" + row.get("memory_id") : String.valueOf(row.get("id")));
      next.put("type", archived ? "MEMORY" : "SESSION_RAG");
      next.put("content", text);
      next.put("sessionId", String.valueOf(row.get("session_id")));
      String question = lastQuestion(asked);
      if (question != null) next.put("askedBefore", question);
      result.computeIfAbsent(anchorId, key -> new ArrayList<Map<String, Object>>()).add(next);
      previousAssistant.put(anchorId, JsonUtils.text(row.get("assistant_text")));
    }
    return result;
  }

  // L4는 모두 볼 수 있고, 그 밖에는 분류된 등급이 허용 등급 이하일 때만 볼 수 있다(미분류는 막는다).
  private static boolean levelAllowed(Object accessLevel, int maxAccessLevel) {
    if (maxAccessLevel >= 4) return true;
    if (!(accessLevel instanceof Number level)) return false;
    return level.intValue() <= maxAccessLevel;
  }

  // AI 답에서 마지막 질문 한 문장(물음표가 있는 문장)만 꺼낸다. 질문이 없으면 null이다.
  // 원문 등급은 소유자 발언 기준이라 AI 답 전체(의견·반응)는 공개 범위를 보장할 수 없어 질문 한 문장만, 최대 길이까지만 쓴다.
  static String lastQuestion(String assistantText) {
    if (assistantText == null || assistantText.isBlank()) return null;
    String[] sentences = assistantText.split("(?<=[.!?。！？])\\s+|\\R+");
    for (int index = sentences.length - 1; index >= 0; index--) {
      String sentence = sentences[index].strip();
      if (sentence.indexOf('?') < 0 && sentence.indexOf('？') < 0) continue;
      int length = sentence.codePointCount(0, sentence.length());
      if (length <= MAX_QUESTION_LENGTH) return sentence;
      // 너무 긴 문장은 질문이 있는 끝부분만 남긴다.
      int start = sentence.offsetByCodePoints(0, length - MAX_QUESTION_LENGTH);
      return "…" + sentence.substring(start).strip();
    }
    return null;
  }
}
