package com.example.everme.support;

import java.util.List;
import java.util.Map;
import com.example.everme.common.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgeResultsTests {
  private final ObjectMapper json = new ObjectMapper();

  @Test
  void verifiesOnlyCompleteInScopeSourcesAndSeparatesViewerIds() {
    KnowledgeResults results = new KnowledgeResults();
    results.add(List.of(Map.of("id", "1", "content", "사과"), Map.of("id", "viewer:1", "content", "배"),
        Map.of("id", "knowledge:1", "requiresRead", true), Map.of("id", "2", "truncated", true, "requiresRead", true),
        Map.of("id", "3", "sessionId", "99")), 99L);
    results.add(List.of(Map.of("id", "1", "content", "사과", "assistantText", "좋아하는 과일은?")), null);
    assertEquals(2, results.records().size());
    assertEquals("좋아하는 과일은?", JsonUtils.path(results.records().getFirst(), "assistantText"));
    results.validate(List.of("1", "viewer:1"));
    for (String invalid : List.of("knowledge:1", "2", "3", "999"))
      assertThrows(RuntimeException.class, () -> results.validate(List.of(invalid)));
  }

  @Test
  void compactsBodiesButPreservesReasoningAndFunctionLinks() {
    Map<String, Object> reasoning = Map.of("type", "reasoning", "id", "rs_keep", "summary", List.of());
    Map<String, Object> first = output("call_one", List.of(Map.of("id", "929", "content", "장송의 프리렌")));
    Map<String, Object> second = output("call_two", List.of(Map.of("id", "929", "content", "장송의 프리렌", "assistantText", "좋아하는 작품은?")));
    List<Object> compact = KnowledgeResults.compact(json, List.of(reasoning, first, second));
    assertSame(reasoning, compact.getFirst());
    assertEquals("call_one", JsonUtils.path(compact.get(1), "call_id"));
    assertTrue(JsonUtils.bool(JsonUtils.path(JsonUtils.list(JsonUtils.parse(json, JsonUtils.path(compact.get(1), "output"))).getFirst(), "referenceOnly")));
    assertTrue(JsonUtils.text(JsonUtils.path(compact.get(2), "output")).contains("좋아하는 작품은?"));
    assertFalse(JsonUtils.text(first.get("output")).contains("referenceOnly"));
  }

  private Map<String, Object> output(String call, Object items) {
    return Map.of("type", "function_call_output", "call_id", call, "output", JsonUtils.write(json, items));
  }
}
