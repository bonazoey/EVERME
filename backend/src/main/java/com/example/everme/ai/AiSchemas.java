package com.example.everme.ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.everme.support.Catalog;

// 구조화 응답과 도구 호출의 JSON 스키마를 정의하고 근거 부족은 NULL로 구분한다.
public class AiSchemas {
  // 스키마는 순수 Map·List로 만든다. 직렬화는 LLM 호출 시 ObjectMapper가 맡는다.
  public AiSchemas() {}

  public Map<String, Object> string() {
    return Map.of("type", "string");
  }

  public Map<String, Object> number() {
    return Map.of("type", "number", "minimum", 0, "maximum", 100);
  }

  public Map<String, Object> integer(int min, int max) {
    return Map.of("type", "integer", "minimum", min, "maximum", max);
  }

  public Map<String, Object> nullable(Map<String, Object> node) {
    return Map.of("anyOf", List.of(node, Map.of("type", "null")));
  }

  public Map<String, Object> array(Map<String, Object> node) {
    return Map.of("type", "array", "items", node);
  }

  public Map<String, Object> array(Map<String, Object> node, int minItems, int maxItems) {
    return Map.of("type", "array", "items", node, "minItems", minItems, "maxItems", maxItems);
  }

  public Map<String, Object> object(Map<String, Map<String, Object>> props) {
    return Map.of(
        "type",
        "object",
        "properties",
        props,
        "required",
        new ArrayList<>(props.keySet()),
        "additionalProperties",
        false);
  }

  public Map<String, Object> enumeration(Collection<String> values) {
    return Map.of("type", "string", "enum", List.copyOf(values));
  }

  public Map<String, Object> ownerReplyWithClassification() {
    // 사용자에게 보여줄 답변을 먼저 생성해 분류·메모 처리보다 먼저 스트리밍한다.
    Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
    properties.put("assistant", string());
    properties.put("requestedMemory", string());
    properties.put("userMessageClassification",
        object(Map.of("level", enumeration(List.of("L1", "L2", "L3", "L4")), "reason", string())));
    return object(properties);
  }

  public Map<String, Object> requestedMemoryMerge() {
    return object(Map.of("overview", string(), "overviewSourceMessageIds", array(string(), 0, 100),
        "groups", array(object(Map.of(
        "kind", enumeration(List.of("SAME", "COMPLEMENTARY", "NEW", "CONFLICT")),
        "text", string(), "sourceMessageIds", array(string(), 1, 100))), 1, 100)));
  }

  // 근거 선택은 내부 검증용이며 기존 owner 응답에는 노출하지 않는다.
  public Map<String, Object> ownerKnowledgeReply() {
    Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : com.example.everme.common.JsonUtils.map(ownerReplyWithClassification().get("properties")).entrySet())
      properties.put(entry.getKey(), com.example.everme.common.JsonUtils.map(entry.getValue()));
    properties.put("selectedMessageIds", array(string()));
    return object(properties);
  }

  public Map<String, Object> dashboardAssessment(Catalog catalog, Map<String, List<String>> allowedEvidence) {
    Map<String, Map<String, Object>> domains = new LinkedHashMap<>();
    for (String domain : catalog.getElementCodesByDomain().keySet()) {
      List<Map<String, Object>> alternatives = new ArrayList<>();
      for (String code : catalog.getElementCodesByDomain().get(domain)) {
        List<String> ids = allowedEvidence.getOrDefault(code, List.of());
        if (!ids.isEmpty()) {
          alternatives.add(object(Map.of("code", enumeration(List.of(code)),
              "sourceIds", array(enumeration(ids), 1, ids.size()))));
        }
      }
      Map<String, Object> evidence;
      if (alternatives.isEmpty()) {
        evidence = array(object(Map.of("code", string(), "sourceIds", array(string()))), 0, 0);
      } else {
        Map<String, Object> item = alternatives.size() == 1 ? alternatives.getFirst() : Map.of("anyOf", alternatives);
        evidence = array(item, 0, alternatives.size());
      }
      Map<String, Object> level = integer(0, alternatives.isEmpty() ? 0 : 4);
      domains.put(domain, object(Map.of(
          "evidenceQuality", object(Map.of("level", level, "explanation", string())),
          "contextualDiversity", object(Map.of("level", level, "explanation", string())),
          "consistency", object(Map.of("level", level, "explanation", string())),
          "explanation", string(), "missingInformation", array(string()),
          "suggestedQuestions", array(string(), 0, 3),
          "evidence", evidence)));
    }
    return object(Map.of("summaryProfile", object(Map.of("title", string(), "description", string(),
        "keywords", array(object(Map.of("label", string(), "description", string())), 0, 5))),
        "domains", object(domains)));
  }

  public Map<String, Object> analysis(Catalog catalog) {
    Map<String, Object> element =
        object(
            Map.of(
                "code",
                enumeration(catalog.getElementCodes()),
                "score",
                number(),
                "strength",
                integer(1, 3),
                "sourceIds",
                array(string()),
                "reason",
                string()));
    Map<String, Object> memory =
        object(
            Map.of(
                "kind",
                enumeration(
                    List.of(
                        "FACT",
                        "EXPERIENCE",
                        "PREFERENCE",
                        "CONDITIONAL_PREFERENCE",
                        "VALUE",
                        "HABIT",
                        "GOAL",
                        "RELATIONSHIP")),
                "content",
                string(),
                "sourceIds",
                array(string()),
                "occurredAt",
                nullable(string())));
    return object(Map.of("observations", array(element), "memories", array(memory)));
  }

  // 정보이용자 질문에 답변하는 메소드
  // 답변은 문장(claim)별로 사실·추론·안내를 나누고 근거 ID를 붙인다. answer·evidenceIds·inferred는 서버가 claims로 계산한다.
  public Map<String, Object> answer() {
    Map<String, Object> claim =
        object(
            Map.of(
                "text",
                string(),
                "type",
                enumeration(List.of("FACT", "INFERENCE", "NOTE")),
                "evidenceIds",
                array(string())));
    Map<String, Object> conflict = object(Map.of("evidenceIds", array(string()), "note", string()));
    Map<String, Object> uncertainty =
        object(
            Map.of(
                "level",
                enumeration(List.of("CERTAIN", "MODERATE", "UNCERTAIN")),
                "reasons",
                array(
                    enumeration(
                        List.of(
                            "INSUFFICIENT_EVIDENCE",
                            "CONFLICTING_RECORDS",
                            "INFERENCE_ONLY",
                            "PARTIAL_INFERENCE",
                            "OUTDATED_RECORD"))),
                "conflicts",
                array(conflict),
                "note",
                string()));
    return object(
        Map.of(
            "claims",
            array(claim, 1, 12),
            "uncertainty",
            uncertainty,
            "stage",
            enumeration(
                List.of(
                    "CHAT_CONTEXT",
                    "VIEWER_RAG",
                    "SUMMARY",
                    "SESSION_RAG",
                    "CONTEXT",
                    "MEMORY",
                    "PROFILE",
                    "INSUFFICIENT")),
            "reason",
            string()));
  }

  public Map<String, Object> tool(
      String name, String description, Map<String, Map<String, Object>> props) {
    return Map.of(
        "type",
        "function",
        "name",
        name,
        "description",
        description,
        "strict",
        true,
        "parameters",
        object(props));
  }
}
