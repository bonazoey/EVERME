package com.example.everme.conversation.support;

import com.example.everme.common.TextValidation;

import java.util.HashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;

/** 서버가 실제 제공한 자료만 출처로 인정하고 조회 여부와 인용 여부를 구분한다. */
public final class AnswerEvidence {
  private static final List<String> TYPES =
      List.of("CHAT_CONTEXT", "SUMMARY", "SESSION_RAG", "MEMORY", "PROFILE", "VIEWER_RAG", "MEMBER_INFORMATION");
  private final Map<String, Map<String, Object>> sources = new LinkedHashMap<>();
  private final Set<String> checked = new HashSet<>();

  public AnswerEvidence() {}

  public void markSourceTypeChecked(String type) {
    checked.add(type);
  }

  // 서버가 제공한 자료의 경로(SESSION_RAG 등)를 반환한다. 제공하지 않은 ID면 null이다.
  public String typeOf(String id) {
    Map<String, Object> source = sources.get(id);
    return source == null ? null : JsonUtils.text(source.get("type"));
  }

  public void add(String type, String id, Object details) {
    markSourceTypeChecked(type);
    Map<String, Object> source =
        JsonUtils.isMap(details) ? JsonUtils.copy(JsonUtils.map(details)) : JsonUtils.object();
    source.put("id", id);
    source.put("type", type);
    sources.put(id, source);
  }

    // 인용 여부와 관계없이 이번 요청에서 제공한 전체 출처를 독립된 복사본으로 반환한다.
    public List<Object> snapshotSources() {
        List<Object> snapshot = new ArrayList<>();
        for (Map<String, Object> source : sources.values()) {
            if (!JsonUtils.bool(source.get("requiresRead")) && !JsonUtils.bool(source.get("truncated"))) {
                snapshot.add(JsonUtils.copy(source));
            }
        }
        return snapshot;
    }

  // 인용 ID·단계를 검증하고 화면용 출처 스냅샷을 만드는 메소드
  public Map<String, Object> buildProvenance(Map<String, Object> answer) {
    String stage = JsonUtils.text(answer.get("stage"));
    Set<String> used = new LinkedHashSet<>();
    Set<String> types = new HashSet<>();
    for (Object idValue : JsonUtils.list(answer.get("evidenceIds"))) {
      String id = JsonUtils.text(idValue);
      Map<String, Object> source = sources.get(id);
      if (source == null) throw ApiException.badGateway("답변이 제공되지 않은 출처를 참조했습니다.");
      used.add(id);
      types.add(JsonUtils.text(source.get("type")));
    }
    boolean valid =
        switch (stage) {
          case "CHAT_CONTEXT" -> types.equals(Set.of("CHAT_CONTEXT")) || (types.isEmpty() && containsOnlyNotes(answer));
          case "SUMMARY" ->
              types.contains("SUMMARY") && Set.of("CHAT_CONTEXT", "SUMMARY").containsAll(types);
          case "VIEWER_RAG" ->
              types.contains("VIEWER_RAG")
                  && Set.of("CHAT_CONTEXT", "SUMMARY", "VIEWER_RAG").containsAll(types);
          case "SESSION_RAG", "CONTEXT" ->
              (types.contains("SESSION_RAG") || types.contains("MEMBER_INFORMATION"))
                  && !types.contains("MEMORY")
                  && !types.contains("PROFILE");
          // 장기기억 단계는 실제 장기기억 인용이 있어야 한다. 해석용 세션 원문은 함께 사용할 수 있다.
          case "MEMORY" ->
              types.contains("MEMORY") && !types.contains("PROFILE");
          case "PROFILE" -> types.contains("PROFILE") && JsonUtils.bool(answer.get("inferred"));
          case "INSUFFICIENT" -> true;
          default -> false;
        };
    if (!valid) throw ApiException.badGateway("답변 단계와 실제 인용 출처가 일치하지 않습니다.");
    TextValidation.modelText(JsonUtils.text(answer.get("reason")), 2000, "답변 판단 근거");
    // 서로 충돌하는 기록은 단계 검증과 별개로 화면에서 비교할 수 있게 출처 목록에 함께 싣는다.
    for (Object conflict : JsonUtils.list(JsonUtils.path(answer, "uncertainty", "conflicts"))) {
      for (Object idValue : JsonUtils.list(JsonUtils.path(conflict, "evidenceIds"))) {
        String id = JsonUtils.text(idValue);
        if (sources.containsKey(id)) used.add(id);
      }
    }
    // 판단 후보가 인용한 기록도 화면 근거 패널에서 번호로 확인할 수 있게 함께 싣는다.
    for (Object candidate : JsonUtils.list(answer.get("candidates"))) {
      for (Object idValue : JsonUtils.list(JsonUtils.path(candidate, "evidenceIds"))) {
        String id = JsonUtils.text(idValue);
        if (sources.containsKey(id)) used.add(id);
      }
    }
    // 인용된 짧은 발언을 해석하는 데 실제 읽은 앞뒤 문답도 평가기에 함께 보낸다.
    List<String> pending = new ArrayList<>(used);
    for (int i = 0; i < pending.size(); i++) {
      Map<String, Object> source = sources.get(pending.get(i));
      for (Object value : JsonUtils.list(source.get("contextIds"))) {
        String id = JsonUtils.text(value);
        if (sources.containsKey(id) && used.add(id)) pending.add(id);
      }
    }
    Map<String, Object> result = JsonUtils.object();
    List<Object> cited = JsonUtils.childList(result, "sources");
    used.forEach(id -> cited.add(sources.get(id)));
    List<Object> routes = JsonUtils.childList(result, "routes");
    for (String type : TYPES) {
      long count =
          sources.values().stream().filter(s -> type.equals(JsonUtils.text(s.get("type")))).count();
      long citedCount =
          used.stream()
              .filter(id -> type.equals(JsonUtils.text(sources.get(id).get("type"))))
              .count();
      Map<String, Object> route = JsonUtils.object();
      route.put("type", type);
      route.put("availableCount", count);
      route.put("citedCount", citedCount);
      route.put(
          "status",
          citedCount > 0
              ? "USED"
              : !checked.contains(type) ? "NOT_CHECKED" : count > 0 ? "PROVIDED" : "EMPTY");
      routes.add(route);
    }
    return result;
  }

  // 인사·되묻기만 있는 응답은 검색 없이도 허용하되 사실·추론에는 적용하지 않는다.
  public static boolean containsOnlyNotes(Map<String, Object> answer) {
    List<Object> claims = JsonUtils.list(answer.get("claims"));
    if (claims.isEmpty()) return false;
    for (Object claim : claims) if (!"NOTE".equals(JsonUtils.path(claim, "type"))) return false;
    return true;
  }
}
