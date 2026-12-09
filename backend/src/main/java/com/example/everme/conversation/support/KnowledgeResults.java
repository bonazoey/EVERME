package com.example.everme.conversation.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;

// 한 요청의 원문을 중복 없이 보존하고 모델에게 보낼 도구 이력만 축약한다.
public final class KnowledgeResults {
  private final Map<String, Object> records = new LinkedHashMap<>();
  private int candidates;
  private int duplicates;

  public void add(Object value, Long excludedSession) {
    for (Object item : JsonUtils.list(value)) {
      String id = JsonUtils.text(JsonUtils.path(item, "id"));
      if (id.isEmpty()) continue;
      candidates++;
      if (JsonUtils.bool(JsonUtils.path(item, "requiresRead"))) continue;
      if (excludedSession != null && excludedSession.toString().equals(JsonUtils.text(JsonUtils.path(item, "sessionId")))) continue;
      if (records.containsKey(id)) duplicates++;
      records.put(id, item);
    }
  }

  public List<Object> getRecords() { return new ArrayList<>(records.values()); }

  public void validateAnswerEvidence(List<Object> ids) {
    for (Object id : ids) {
      if (!(id instanceof String key) || !records.containsKey(key))
        throw ApiException.badGateway("답변 근거가 이번 요청에서 확인한 원문이 아닙니다.");
    }
  }

  public void log(int selected) {
    org.slf4j.LoggerFactory.getLogger(KnowledgeResults.class).info(
        "knowledge_results req={} candidates={} uniqueRecords={} duplicatesRemoved={} selectedRecords={}",
        Log.requestNumber(), candidates, records.size(), duplicates, selected);
  }

  // 마지막의 완전한 원문을 우선하며 프로토콜·reasoning 항목은 수정하지 않는다.
  public static List<Object> compactModelInput(ObjectMapper json, List<Object> input) {
    Map<String, Integer> last = new LinkedHashMap<>();
    Map<String, Boolean> complete = new LinkedHashMap<>();
    List<Object> result = new ArrayList<>();
    for (int i = 0; i < input.size(); i++) {
      Map<String, Object> entry = JsonUtils.map(input.get(i));
      result.add(entry);
      if (!"function_call_output".equals(entry.get("type"))) continue;
      Object parsed = JsonUtils.parse(json, entry.get("output"));
      for (Object item : JsonUtils.list(parsed)) {
        String id = JsonUtils.text(JsonUtils.path(item, "id"));
        boolean full = !JsonUtils.bool(JsonUtils.path(item, "requiresRead"));
        if (!id.isEmpty() && (full || !Boolean.TRUE.equals(complete.get(id)))) {
          last.put(id, i);
          complete.put(id, full);
        }
      }
    }
    for (int i = 0; i < result.size(); i++) {
      Map<String, Object> entry = JsonUtils.map(result.get(i));
      if (!"function_call_output".equals(entry.get("type"))) continue;
      Object parsed = JsonUtils.parse(json, entry.get("output"));
      if (!(parsed instanceof List<?> list)) continue;
      List<Object> items = new ArrayList<>();
      for (Object item : list) {
        String id = JsonUtils.text(JsonUtils.path(item, "id"));
        Integer position = last.get(id);
        items.add(position != null && position != i ? Map.of("id", id, "referenceOnly", true) : item);
      }
      Map<String, Object> copy = new LinkedHashMap<>(entry);
      copy.put("output", JsonUtils.write(json, items));
      result.set(i, copy);
    }
    return result;
  }
}
