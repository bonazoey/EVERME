package com.example.everme.member.support;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;

// 원본 출처를 관리하고 LLM의 의미 병합 결과를 검증한다.
public final class RequestedMemories {
  private RequestedMemories() {}

  public static List<String> extractSourceMessageIds(List<Map<String, Object>> memories) {
    Set<String> ids = new LinkedHashSet<>();
    for (Map<String, Object> memory : memories) {
      if (memory.get("sourceMessageIds") instanceof List<?> values) {
        for (Object value : values) ids.add(value.toString());
      } else if (memory.get("sources") instanceof List<?> values) {
        for (Object value : values) {
          if (!(value instanceof Map<?, ?> source) || source.get("sourceMessageId") == null)
            throw new IllegalArgumentException("Invalid memory source");
          ids.add(source.get("sourceMessageId").toString());
        }
      } else if (memory.get("sourceMessageId") != null) {
        ids.add(memory.get("sourceMessageId").toString());
      } else throw new IllegalArgumentException("Missing memory source");
    }
    for (String id : ids) if (!id.matches("[0-9]+")) throw new IllegalArgumentException("Invalid source ID");
    return new ArrayList<>(ids);
  }

  // 병합 전 원문은 information에 복사하지 않고 접근 범위를 확인한 대화 기록에서 복원한다.
  public static List<Map<String, Object>> restoreMemorySources(List<Map<String, Object>> memories,
      List<Map<String, Object>> originals) {
    Map<String, Map<String, Object>> indexed = new LinkedHashMap<>();
    for (Map<String, Object> source : originals) indexed.put(source.get("sourceMessageId").toString(), source);
    List<Map<String, Object>> restored = new ArrayList<>();
    for (String id : extractSourceMessageIds(memories)) {
      Map<String, Object> source = indexed.get(id);
      if (source != null) restored.add(new LinkedHashMap<>(source));
    }
    return restored;
  }

  public static List<Map<String, Object>> sources(List<Map<String, Object>> memories) {
    List<Map<String, Object>> result = new ArrayList<>();
    for (Map<String, Object> memory : memories) {
      List<?> originals = memory.get("sources") instanceof List<?> list ? list : List.of(memory);
      for (Object original : originals) {
        if (!(original instanceof Map<?, ?> source) || !(source.get("text") instanceof String))
          throw new IllegalArgumentException("Invalid memory source");
        Object sourceId = source.get("sourceMessageId");
        if (sourceId == null && source.get("sourceMessageIds") instanceof List<?> ids && ids.size() == 1)
          sourceId = ids.getFirst();
        if (sourceId == null) throw new IllegalArgumentException("Memory originals must be restored");
        Map<String, Object> copy = new LinkedHashMap<>();
        for (String field : List.of("text", "level", "createdAt", "sourceMessageId")) {
          if (source.get(field) != null) copy.put(field, source.get(field));
        }
        copy.put("sourceMessageId", sourceId.toString());
        result.add(copy);
      }
    }
    return result;
  }

  // LLM이 원본을 누락·중복·위조하거나 독립·상충 기억을 합치면 전체 제안을 거부한다.
  public static List<Map<String, Object>> consolidateMemories(List<Map<String, Object>> memories, Map<String, Object> proposal) {
    Map<String, Map<String, Object>> available = new LinkedHashMap<>();
    for (Map<String, Object> source : sources(memories)) {
      String id = source.get("sourceMessageId").toString();
      if (available.put(id, source) != null) throw new IllegalArgumentException("Duplicate source");
    }
    if (!(proposal.get("groups") instanceof List<?> groups) || groups.isEmpty())
      throw new IllegalArgumentException("Missing groups");
    List<Map<String, Object>> result = new ArrayList<>();
    for (Object value : groups) {
      if (!(value instanceof Map<?, ?> group) || !(group.get("text") instanceof String text)
          || text.isBlank() || text.length() > 2000 || !(group.get("sourceMessageIds") instanceof List<?> ids)
          || ids.isEmpty() || !(group.get("kind") instanceof String kind)
          || !List.of("SAME", "COMPLEMENTARY", "NEW", "CONFLICT").contains(kind)
          || ((kind.equals("NEW") || kind.equals("CONFLICT")) && ids.size() != 1))
        throw new IllegalArgumentException("Invalid group");
      List<Map<String, Object>> originals = new ArrayList<>();
      List<String> sourceIds = new ArrayList<>();
      int highest = 0;
      for (Object id : ids) {
        if (!(id instanceof String sourceId)) throw new IllegalArgumentException("Invalid source ID");
        Map<String, Object> source = available.remove(sourceId);
        if (source == null) throw new IllegalArgumentException("Unknown or repeated source");
        originals.add(source);
        sourceIds.add(sourceId);
        String level = String.valueOf(source.get("level"));
        highest = Math.max(highest, level.matches("L[1-4]") ? level.charAt(1) - '0' : 4);
      }
      Map<String, Object> merged = new LinkedHashMap<>(originals.getFirst());
      // 단독 기억은 모델이 다시 쓰지 않게 원문을 그대로 유지한다.
      merged.put("text", originals.size() == 1 ? originals.getFirst().get("text") : text.strip());
      merged.put("level", "L" + highest);
      merged.put("sourceMessageIds", sourceIds);
      merged.remove("sourceMessageId");
      merged.remove("sources");
      merged.put("updatedAt", OffsetDateTime.now().toString());
      merged.put("mergeKind", kind);
      result.add(merged);
    }
    if (!available.isEmpty()) throw new IllegalArgumentException("Omitted source");
    return result;
  }

  // 원본별 정보를 유지해야 수정·삭제 후에도 남은 출처의 등급과 문구를 복원할 수 있다.
  public static List<Map<String, Object>> update(List<Map<String, Object>> existing,
      Long messageId, String memory, String level) {
    Map<String, Map<String, Object>> bySource = new LinkedHashMap<>();
    List<Map<String, Object>> untracked = new ArrayList<>();
    String removed = messageId.toString();
    for (Map<String, Object> entry : sources(existing)) {
      List<?> sources = entry.get("sources") instanceof List<?> list ? list : List.of(entry);
      for (Object value : sources) {
        if (!(value instanceof Map<?, ?> source) || !(source.get("text") instanceof String text)) continue;
        Map<String, Object> copy = new LinkedHashMap<>();
        for (String field : List.of("text", "level", "createdAt", "sourceMessageId")) {
          if (source.get(field) != null) copy.put(field, source.get(field));
        }
        Object id = source.get("sourceMessageId");
        if (id == null) untracked.add(copy);
        else if (!removed.equals(id.toString())) bySource.put(id.toString(), copy);
      }
    }
    if (memory != null && !memory.isBlank()) {
      bySource.put(removed, new LinkedHashMap<>(Map.of("text", memory.strip(), "level", level,
          "createdAt", OffsetDateTime.now().toString(), "sourceMessageId", removed)));
    }
    List<Map<String, Object>> all = new ArrayList<>(untracked);
    all.addAll(bySource.values());
    List<Map<String, Object>> result = new ArrayList<>();
    // 문구가 같아도 서로 다른 원본은 유지하고, 의미 병합은 LLM에만 맡긴다.
    for (Map<String, Object> source : all) {
      if (((String) source.get("text")).isBlank()) continue;
      Map<String, Object> entry = new LinkedHashMap<>(source);
      String sensitivity = String.valueOf(source.get("level"));
      entry.put("level", sensitivity.matches("L[1-4]") ? sensitivity : "L4");
      entry.put("sourceMessageIds", source.get("sourceMessageId") == null
          ? List.of() : List.of(source.get("sourceMessageId").toString()));
      entry.remove("sourceMessageId");
      entry.remove("sources");
      entry.put("updatedAt", OffsetDateTime.now().toString());
      result.add(entry);
    }
    return result;
  }
}
