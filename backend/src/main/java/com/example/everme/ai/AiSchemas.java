package com.example.everme.ai;

import com.example.everme.common.JsonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.everme.clone.support.Catalog;

// 구조화 응답과 도구 호출의 JSON 스키마를 정의하고 근거 부족은 NULL로 구분한다.
public class AiSchemas {
    // AI가 돌려줄 JSON 형식을 만드는 객체를 준비한다.
    public AiSchemas() {
    }

    // 문자열을 받는 형식을 만든다.
    public Map<String, Object> string() {
        return Map.of("type", "string");
    }

    // 0~100 사이 숫자를 받는 형식을 만든다.
    public Map<String, Object> number() {
        return Map.of("type", "number", "minimum", 0, "maximum", 100);
    }

    // 지정한 범위의 정수를 받는 형식을 만든다.
    public Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    // 값 대신 null도 받을 수 있게 한다.
    public Map<String, Object> nullable(Map<String, Object> node) {
        return Map.of("anyOf", List.of(node, Map.of("type", "null")));
    }

    // 같은 형식의 값을 담는 목록을 만든다. 필요하면 개수도 제한한다.
    public Map<String, Object> array(Map<String, Object> node) {
        return Map.of("type", "array", "items", node);
    }

    // 같은 형식의 값을 담는 목록을 만든다. 필요하면 개수도 제한한다.
    public Map<String, Object> array(Map<String, Object> node, int minItems, int maxItems) {
        return Map.of("type", "array", "items", node, "minItems", minItems, "maxItems", maxItems);
    }

    // 정해진 필드를 모두 포함하고 다른 필드는 받지 않는 객체 형식을 만든다.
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

    // 주어진 문자열 중 하나만 고를 수 있게 한다.
    public Map<String, Object> enumeration(Collection<String> values) {
        return Map.of("type", "string", "enum", List.copyOf(values));
    }

    // 소유자에게 할 답변, 기억 요청, 공개 등급을 함께 받는 형식을 만든다.
    public Map<String, Object> ownerReplyWithClassification() {
        // 사용자에게 보여줄 답변을 먼저 생성해 분류·메모 처리보다 먼저 스트리밍한다.
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        properties.put("assistant", string());
        properties.put("requestedMemory", string());
        properties.put("userMessageClassification",
                object(Map.of("level", enumeration(List.of("L1", "L2", "L3", "L4")), "reason", string())));
        return object(properties);
    }

    // 기억을 합친 결과와 각 내용의 원문 ID를 받는 형식을 만든다.
    public Map<String, Object> requestedMemoryMerge() {
        return object(Map.of("overview", string(), "overviewSourceMessageIds", array(string(), 0, 100),
                "groups", array(object(Map.of(
                        "kind", enumeration(List.of("SAME", "COMPLEMENTARY", "NEW", "CONFLICT")),
                        "text", string(), "sourceMessageIds", array(string(), 1, 100))), 1, 100)));
    }

    // 소유자 답변과 내부 검증용 원문 ID를 받는 형식을 만든다. ID는 화면 응답에 노출하지 않는다.
    public Map<String, Object> ownerKnowledgeReply() {
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : JsonUtils
                .map(ownerReplyWithClassification().get("properties")).entrySet())
            properties.put(entry.getKey(), JsonUtils.map(entry.getValue()));
        properties.put("selectedMessageIds", array(string()));
        return object(properties);
    }

    // 현재 질문을 원문 그대로 검색할 수 있는지만 판정한다.
    public Map<String, Object> searchQuestionDecision() {
        return object(Map.of("needsContext", Map.of("type", "boolean"),
                "requiresInference", Map.of("type", "boolean")));
    }

    // 생략된 후속 질문을 문맥으로 보완하고 참조 위치를 함께 받는다.
    public Map<String, Object> contextualSearchQuery() {
        return object(Map.of("resolved", Map.of("type", "boolean"), "query", string(),
                "referenceIds", array(string(), 0, 5), "clarifyQuestion", string()));
    }

    // 요소별로 허용된 근거만 사용하도록 대시보드 평가 형식을 만든다.
    public Map<String, Object> dashboardAssessment(Catalog catalog, Map<String, List<String>> allowedEvidence) {
        Map<String, Map<String, Object>> domains = new LinkedHashMap<>();
        for (String domain : catalog.getElementCodesByDomain().keySet()) {
            List<Map<String, Object>> alternatives = evidenceAlternatives(catalog.getElementCodesByDomain().get(domain),
                    allowedEvidence);
            Map<String, Object> evidence;
            if (alternatives.isEmpty()) {
                evidence = array(object(Map.of("code", string(), "sourceIds", array(string()))), 0, 0);
            } else {
                Map<String, Object> item = alternatives.size() == 1 ? alternatives.getFirst()
                        : Map.of("anyOf", alternatives);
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

    // 각 요소에서 실제로 사용할 수 있는 근거 ID만 선택지로 만든다.
    private List<Map<String, Object>> evidenceAlternatives(List<String> codes,
            Map<String, List<String>> allowedEvidence) {
        List<Map<String, Object>> alternatives = new ArrayList<>();
        for (String code : codes) {
            List<String> ids = allowedEvidence.getOrDefault(code, List.of());
            if (!ids.isEmpty()) {
                alternatives.add(object(Map.of("code", enumeration(List.of(code)),
                        "sourceIds", array(enumeration(ids), 1, ids.size()))));
            }
        }
        return alternatives;
    }

    // 분석 점수와 기억, 각 결과의 근거 ID를 받는 형식을 만든다.
    public Map<String, Object> analysis(Catalog catalog) {
        Map<String, Object> element = object(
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
        Map<String, Object> memory = object(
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

    // 검색 근거의 충분성과 보완 검색어를 최대 한 개 받는다.
    public Map<String, Object> searchCoverage() {
        return object(Map.of("sufficient", Map.of("type", "boolean"),
                "queries", array(string(), 0, 1)));
    }

    // 답변에 필요한 사실의 누락과 근거 없는 주장을 수정 항목으로 받는다.
    public Map<String, Object> answerReview() {
        Map<String, Object> issue = object(Map.of(
                "type", enumeration(List.of("MISSING_FACT", "MISSING_INFERENCE", "UNSUPPORTED_CLAIM", "REDUNDANT_CANDIDATES")),
                "claimIndex", integer(0, 12),
                "description", string(),
                "evidenceIds", array(string(), 1, 128)));
        return object(Map.of("needsRevision", Map.of("type", "boolean"), "issues", array(issue, 0, 12)));
    }

    // 답변의 문장별 근거 판정과 전체 신뢰도 점수를 받는 형식을 만든다.
    public Map<String, Object> reliability() {
        Map<String, Map<String, Object>> claim = new LinkedHashMap<>();
        claim.put("index", integer(1, 12));
        claim.put(
                "verdict",
                enumeration(List.of("SUPPORTED", "PARTIAL", "UNSUPPORTED", "REASONABLE", "WEAK", "NOT_APPLICABLE")));
        claim.put("note", string());
        Map<String, Map<String, Object>> properties = new LinkedHashMap<>();
        properties.put("claims", array(object(claim), 1, 12));
        properties.put("score", integer(0, 100));
        properties.put("summary", string());
        return object(properties);
    }

    // 대변인 답변의 사실·추론·근거와 불확실성을 받는 형식을 만든다.
    public Map<String, Object> answer() {
        Map<String, Object> claim = object(
                Map.of(
                        "text",
                        string(),
                        "type",
                        enumeration(List.of("FACT", "INFERENCE", "NOTE")),
                        "evidenceIds",
                        array(string())));
        Map<String, Object> conflict = object(Map.of("evidenceIds", array(string()), "note", string()));
        Map<String, Object> uncertainty = object(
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
        // 예측·가능성 질문의 판단 후보(최대 3개). 답할 판단이 하나뿐이거나 기록으로 직접 답하면 빈 배열이다.
        Map<String, Object> candidate = object(
                Map.of(
                        "answer",
                        string(),
                        "probability",
                        integer(0, 100),
                        "reasoning",
                        string(),
                        "evidenceIds",
                        array(string())));
        return object(
                Map.of(
                        "claims",
                        array(claim, 1, 12),
                        "candidates",
                        array(candidate, 0, 3),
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

    // AI가 호출할 도구의 이름, 설명, 입력 형식을 만든다.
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
