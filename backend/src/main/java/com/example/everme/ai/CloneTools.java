package com.example.everme.ai;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.method.MethodToolCallback;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;
import com.example.everme.support.Catalog;
import com.example.everme.service.KeywordSearchService;
import com.example.everme.service.MemoryService;
import com.example.everme.service.NeighborContextService;
import com.example.everme.service.AnalysisService;

import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 서버가 선택한 소유자 범위를 도구에 고정하고 일반 기억·프로필 서비스를 호출한다.
@Component
public class CloneTools {
  // 필드
  // 도구 스키마·인자·결과는 단순 JSON이라 Spring 설정 없이 고정 ObjectMapper로 변환한다.
  private static final ObjectMapper TOOL_JSON = new ObjectMapper();

  // ==================================================================================================================
  // ⚠️ [검토 필요 · 임시 기준] 분석 프로필 요소의 접근 등급 (2026-12-01)
  // 현재는 건강·종교에 직접 해당하는 요소만 L3로 두고, L3 미만 정보이용자에게 제공하지 않는다.
  // 나머지 요소는 모두 L1로 취급한다. 요소별 세밀한 등급은 팀 논의 후 이 목록에서 수정한다.
  // 논의 후보: habits.sleep_regularity(취침 규칙성)·habits.exercise(운동) → 건강(L3)?,
  //           values.financial_comfort·interests.finance(경제) → L2?, relations.intimacy_speed(친밀감) → L2?
  // ==================================================================================================================
  private static final int SENSITIVE_PROFILE_LEVEL = 3;
  private static final Set<String> SENSITIVE_PROFILE_CODES =
      Set.of("values.health", "values.spirituality", "habits.health_checks");

  // 기억 검색 도구가 최근 원문(최근 100쌍)에서 추가로 돌려주는 최대 건수. 관련 없는 근거가 늘지 않도록 작게 둔다.
  private static final int RECENT_TOOL_LIMIT = 5;
  // 기억 검색 도구가 받는 최대 키워드 수와 키워드 검색으로 돌려주는 최대 건수
  private static final int MAX_TOOL_KEYWORDS = 5;
  private static final int KEYWORD_TOOL_LIMIT = 5;

  private final AnalysisService analysis;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final MemoryService retrieval;
  private final KeywordSearchService keywordSearch;
  private final NeighborContextService neighborContext;

  // 생성자
  public CloneTools(
      AnalysisService analysis, Catalog catalog, AiSchemas schemas, MemoryService retrieval,
      KeywordSearchService keywordSearch, NeighborContextService neighborContext) {
    this.analysis = analysis;
    this.catalog = catalog;
    this.schemas = schemas;
    this.retrieval = retrieval;
    this.keywordSearch = keywordSearch;
    this.neighborContext = neighborContext;
  }

  // 정보이용자 접근 등급 이하의 최근 원문과 장기 기억을 검색하는 도구를 구성하는 메소드
  // knownSourceIds는 답변 전 검색으로 이미 제공한 최근 원문 id이며, 도구 결과에서 다시 싣지 않는다.
  public ToolCallback memory(String owner, int maxAccessLevel, Set<String> knownSourceIds) {
    return callback(
        owner,
        schemas.tool(
            "searchLongTermMemory",
            "현재 근거가 부족할 때 소유자의 최근 대화 원문과 장기 기억을 검색. "
                + "query는 질문 대상의 구체적인 이름·동의어·관련어를 넣어 넓힌 벡터 검색어, "
                + "keywords는 원문에 글자 그대로 들어 있을 만한 두 글자 이상 명사 1~5개(예: 수채화, 합창단, 고양이)",
            Map.of("query", schemas.string(), "keywords", schemas.array(schemas.string(), 1, MAX_TOOL_KEYWORDS))),
        Map.of("ownerEmail", owner, "maxAccessLevel", maxAccessLevel, "knownSourceIds", Set.copyOf(knownSourceIds)),
        String.class,
        List.class);
  }

  // 현재 정보이용자의 대화방 이력 검색 도구를 구성하는 메소드
  public ToolCallback viewerHistory(String owner, String viewer, Long session) {
    return callback(
        owner,
        schemas.tool(
            "searchViewerHistory",
            "현재 대화 문맥과 요약에 없는 정보이용자 본인의 이전 대화를 현재 대화방에서 검색",
            Map.of("query", schemas.string())),
        Map.of("ownerEmail", owner, "viewerEmail", viewer, "sessionId", session),
        String.class);
  }

  @Tool(description = "정보이용자 본인의 현재 대화방 이력을 검색합니다. 소유자 사실 근거가 아닙니다.")
  public List<Object> searchViewerHistory(
      @ToolParam(description = "이전 대화 검색어") String query, ToolContext toolContext) {
    Validation.text(query, 1000, "검색어");
    String owner = owner(toolContext);
    if (!(toolContext.getContext().get("viewerEmail") instanceof String viewer)
        || !(toolContext.getContext().get("sessionId") instanceof Long session)) {
      throw ApiException.invalid("정보이용자 검색 범위가 필요합니다.");
    }
    List<Object> items = JsonUtils.array();
    // 과거 viewer 이력의 NULL 임베딩은 검색 시 현재 범위의 원문으로만 보완한다.
    retrieval.prepareViewerHistory(owner, viewer, session);
    for (Document document : retrieval.viewerHistory(owner, viewer, session, query)) {
      Map<String, Object> item = JsonUtils.object();
      item.put("id", "viewer:" + document.getId());
      item.put("messageId", document.getId());
      item.put("sessionId", session.toString());
      item.put("content", document.getText());
      item.put("scope", "VIEWER_CONVERSATION");
      if (document.getScore() != null) item.put("similarity", document.getScore());
      items.add(item);
    }
    return items;
  }

  // 소유자의 최근 원문과 장기 기억을 모델이 만든 검색어로 검색하는 도구 메소드
  // 답변 전 검색은 질문 문장 그대로 찾기 때문에, 질문과 표현이 다른 원문(예: "AI" 질문과 "클로드" 기록)을 놓칠 수 있다.
  // 그래서 최근 원문도 넓힌 검색어로 다시 찾는다. 최근 원문은 route=SESSION_RAG, 장기 기억은 route=MEMORY로 구분한다.
  // 벡터 검색이 놓친 원문(긴 원문 속 특정 단어)은 keywords로 글자 포함 여부를 검색해 보완한다(하이브리드 검색).
  @Tool(description = "현재 근거가 부족할 때 소유자의 최근 대화 원문과 장기 기억을 검색합니다.")
  public List<Object> searchLongTermMemory(
      @ToolParam(description = "질문 대상의 구체적인 이름·동의어를 넣어 넓힌 벡터 검색어") String query,
      @ToolParam(description = "원문에 글자 그대로 들어 있을 만한 두 글자 이상 명사 1~5개") List<String> keywords,
      ToolContext toolContext) {
    String owner = owner(toolContext);
    Validation.text(query, 1000, "검색어");
    int maxAccessLevel = maxAccessLevel(toolContext);
    // 답변 전 검색으로 이미 준 원문과 이번 도구 결과끼리 중복되지 않게 이미 실은 id를 모은다.
    Set<String> seen = knownSourceIds(toolContext);
    List<Object> items = JsonUtils.array();
    int recentCount = 0;
    for (Document document : retrieval.context(owner, null, query, maxAccessLevel)) {
      if (recentCount >= RECENT_TOOL_LIMIT) break;
      if (!seen.add(document.getId())) continue;
      Map<String, Object> item = JsonUtils.object();
      item.put("id", document.getId());
      item.put("route", "SESSION_RAG");
      item.put("messageId", document.getId());
      item.put("content", String.valueOf(document.getMetadata().get("user_text")));
      item.put("sessionId", String.valueOf(document.getMetadata().get("session_id")));
      item.put("scope", "OWNER_FACT");
      if (document.getScore() != null) item.put("similarity", document.getScore());
      items.add(item);
      recentCount++;
    }
    // 이미 실은 원문을 건너뛰어도 5건을 채울 수 있게 DB에서는 두 배를 받아 온다.
    int keywordCount = 0;
    for (Map<String, Object> row : keywordSearch.search(owner, query, keywords, maxAccessLevel, KEYWORD_TOOL_LIMIT * 2)) {
      if (keywordCount >= KEYWORD_TOOL_LIMIT) break;
      String id = String.valueOf(row.get("id"));
      if (!seen.add(id)) continue;
      keywordCount++;
      Map<String, Object> item = JsonUtils.object();
      item.put("id", id);
      item.put("route", "SESSION_RAG");
      item.put("messageId", id);
      item.put("content", JsonUtils.text(row.get("user_text")));
      item.put("sessionId", String.valueOf(row.get("session_id")));
      item.put("scope", "OWNER_FACT");
      item.put("matchedKeywordCount", ((Number) row.get("matched")).intValue());
      if (row.get("similarity") instanceof Number similarity) item.put("similarity", similarity.doubleValue());
      items.add(item);
    }
    // 찾은 최근 원문마다 같은 대화방의 바로 앞뒤 원문을 context로 붙인다. 이미 실은 원문은 다시 싣지 않는다.
    List<String> anchorIds = new ArrayList<String>();
    for (Object item : items) anchorIds.add(JsonUtils.text(JsonUtils.path(item, "id")));
    Map<String, List<Map<String, Object>>> neighbors = neighborContext.neighbors(owner, anchorIds, maxAccessLevel, seen);
    for (Object item : items) {
      List<Map<String, Object>> context = neighbors.get(JsonUtils.text(JsonUtils.path(item, "id")));
      if (context != null) JsonUtils.map(item).put("context", context);
    }
    // 장기기억 항목 → 원본 소유자 대화 메시지 id. 직전 질문·발언을 찾는 데만 쓰고 모델에는 보내지 않는다.
    Map<Map<String, Object>, String> memoryAnchors = new IdentityHashMap<Map<String, Object>, String>();
    for (Document document : retrieval.memories(owner, query, maxAccessLevel)) {
      Map<String, Object> meta = JsonUtils.map(JsonUtils.convert(TOOL_JSON, document.getMetadata()));
      Map<String, Object> item = JsonUtils.object();
      String anchor = JsonUtils.text(meta.get("message_id"));
      if (!anchor.isBlank()) memoryAnchors.put(item, anchor);
      item.put("id", "memory:" + document.getId());
      item.put("route", "MEMORY");
      item.put("kind", JsonUtils.text(meta.get("kind")));
      item.put(
          "content",
          JsonUtils.text(meta.get("record_type")).equals("conversation_archive")
              ? JsonUtils.text(meta.get("user_text"))
              : document.getText());
      item.put("sourceIds", meta.get("source_ids"));
      item.put("sourceExcerpts", meta.get("source_excerpts"));
      item.put("occurredAt", meta.get("occurred_at"));
      item.put("sessionId", JsonUtils.text(meta.get("session_id")));
      item.put("scope", "OWNER_FACT");
      if (document.getScore() != null) item.put("similarity", document.getScore());
      items.add(item);
    }
    attachPrecedingTurns(owner, maxAccessLevel, items, memoryAnchors);
    return items;
  }

  // 원문·앞뒤 원문·장기기억마다 그 발언을 이끌어 낸 직전 AI 질문(askedBefore)을 붙인다. 짧은 대답("장송의 프리렌")의 뜻을 정하는 문맥이다.
  // 장기기억은 앞뒤 원문을 따로 싣지 않으므로 직전 소유자 발언(previousAnswer, 인용 가능)도 함께 붙인다.
  // 최근 원문은 직전 소유자 발언이 앞(before) 원문으로 이미 실려 있어 질문만 붙인다.
  private void attachPrecedingTurns(String owner, int maxAccessLevel, List<Object> items, Map<Map<String, Object>, String> memoryAnchors) {
    List<String> turnIds = new ArrayList<String>(memoryAnchors.values());
    for (Object item : items) {
      if (memoryAnchors.containsKey(JsonUtils.map(item))) continue;
      turnIds.add(JsonUtils.text(JsonUtils.path(item, "id")));
      for (Object neighbor : JsonUtils.list(JsonUtils.path(item, "context"))) turnIds.add(JsonUtils.text(JsonUtils.path(neighbor, "id")));
    }
    Map<String, Map<String, Object>> turns = neighborContext.precedingTurns(owner, turnIds, maxAccessLevel);
    // 장기기억은 뒤에 이어진 소유자 대답(nextAnswers)도 붙인다. 주제만 꺼낸 기억 뒤에 구체적인 대답이 오는 경우가 많다.
    Map<String, List<Map<String, Object>>> following = neighborContext.followingTurns(owner, memoryAnchors.values(), maxAccessLevel);
    for (Object value : items) {
      Map<String, Object> item = JsonUtils.map(value);
      String anchor = memoryAnchors.get(item);
      if (anchor != null) {
        Map<String, Object> turn = turns.get(anchor);
        if (turn != null && turn.get("askedBefore") != null) item.put("askedBefore", turn.get("askedBefore"));
        if (turn != null && turn.get("previousAnswer") != null) item.put("previousAnswer", turn.get("previousAnswer"));
        if (following.get(anchor) != null) item.put("nextAnswers", following.get(anchor));
        continue;
      }
      putAskedBefore(item, turns.get(JsonUtils.text(item.get("id"))));
      for (Object neighbor : JsonUtils.list(item.get("context"))) {
        putAskedBefore(JsonUtils.map(neighbor), turns.get(JsonUtils.text(JsonUtils.path(neighbor, "id"))));
      }
    }
  }

  private static void putAskedBefore(Map<String, Object> target, Map<String, Object> turn) {
    if (turn != null && turn.get("askedBefore") != null) target.put("askedBefore", turn.get("askedBefore"));
  }

  // 정보이용자 접근 등급으로 볼 수 있는 분석 프로필 요소만 조회하는 도구를 구성하는 메소드
  public ToolCallback createProfileElementScoresTool(String owner, int maxAccessLevel) {
    List<String> codes = catalog.getElementCodes().stream()
        .filter(code -> isProfileElementVisible(code, maxAccessLevel))
        .toList();
    return callback(
        owner,
        schemas.tool(
            "getAnalysisProfile",
            "기억으로 판단 불가능한 성향·선택을 추정할 때 관련 요소 조회",
            Map.of("codes", schemas.array(schemas.enumeration(codes), 1, 20))),
        Map.of("ownerEmail", owner, "maxAccessLevel", maxAccessLevel),
        List.class);
  }

  // 소유자의 분석 프로필을 조회하는 도구 메소드
  @Tool(description = "기억으로 판단할 수 없는 성향과 선택을 추정하기 위해 관련 분석 요소를 조회합니다.")
  public Map<String, Object> getAnalysisProfile(
      @ToolParam(description = "조회할 분석 요소 코드 목록, 1~20개") List<String> codes,
      ToolContext toolContext) {
    String owner = owner(toolContext);
    if (codes == null || codes.isEmpty() || codes.size() > 20) {
      throw ApiException.invalid("관련 프로필 요소는 1~20개만 조회할 수 있습니다.");
    }
    int maxAccessLevel = maxAccessLevel(toolContext);
    Map<String, Object> profile = JsonUtils.map(analysis.getProfileSnapshot(owner).get("elements"));
    Map<String, Object> points = JsonUtils.object();
    for (String code : codes) {
      // 도구 스키마에서 빠진 요소를 모델이 요청해도 접근 등급 밖이면 결과에 넣지 않는다.
      if (!isProfileElementVisible(code, maxAccessLevel)) continue;
      Map<String, Object> definition = catalog.getElementDefinition(code);
      Object point = profile.get(code);
      if (JsonUtils.isNumber(JsonUtils.path(point, "score"))) {
        Map<String, Object> detail = JsonUtils.object();
        detail.put("definition", definition);
        detail.put("value", point);
        points.put(code, detail);
      }
    }
    return points;
  }

  public Map<String, Object> descriptor(ToolCallback callback) {
    ToolDefinition definition = callback.getToolDefinition();
    Map<String, Object> descriptor = JsonUtils.object();
    descriptor.put("type", "function");
    descriptor.put("name", definition.name());
    descriptor.put("description", definition.description());
    descriptor.put("strict", true);
    try {
      descriptor.put("parameters", TOOL_JSON.readValue(definition.inputSchema(), Map.class));
      return descriptor;
    } catch (Exception failure) {
      throw new IllegalStateException("Invalid tool schema", failure);
    }
  }

  // 서버가 선택한 소유자·접근 범위와 도구 콜백을 연결하는 메소드 (argumentTypes는 ToolContext 앞의 도구 인자 타입 순서)
  private ToolCallback callback(
      String owner, Map<String, Object> schema, Map<String, Object> scope, Class<?>... argumentTypes) {
    ToolDefinition definition =
        ToolDefinition.builder()
            .name(JsonUtils.text(schema.get("name")))
            .description(JsonUtils.text(schema.get("description")))
            .inputSchema(JsonUtils.write(TOOL_JSON, schema.get("parameters")))
            .build();
    MethodToolCallback delegate;
    Class<?>[] parameterTypes = new Class<?>[argumentTypes.length + 1];
    for (int i = 0; i < argumentTypes.length; i++) parameterTypes[i] = argumentTypes[i];
    parameterTypes[argumentTypes.length] = ToolContext.class;
    try {
      delegate =
          MethodToolCallback.builder()
              .toolDefinition(definition)
              .toolObject(this)
              .toolMethod(
                  CloneTools.class.getMethod(definition.name(), parameterTypes))
              // 도구 결과(Map·List)는 JSON 문자열로 모델에 돌려준다. toString()은 JSON이 아니다.
              .toolCallResultConverter((result, type) -> JsonUtils.write(TOOL_JSON, result))
              .build();
    } catch (NoSuchMethodException failure) {
      throw new IllegalStateException("등록된 도구 메소드를 찾을 수 없습니다.", failure);
    }
    ToolContext toolContext = new ToolContext(scope);
    Map<String, Object> properties = JsonUtils.map(JsonUtils.path(schema, "parameters", "properties"));
    return new ToolCallback() {
      public ToolDefinition getToolDefinition() {
        return definition;
      }

      public String call(String input) {
        Object args;
        try {
          args = TOOL_JSON.readValue(input, Object.class);
        } catch (Exception failure) {
          throw ApiException.invalid("도구 인자 JSON 오류입니다.");
        }
        if (!JsonUtils.isMap(args)) {
          throw ApiException.invalid("도구 인자는 객체여야 합니다.");
        }
        for (String field : JsonUtils.map(args).keySet()) {
          if (!properties.containsKey(field)) {
            throw ApiException.invalid("허용되지 않은 도구 인자입니다.");
          }
        }
        try {
          return delegate.call(input, toolContext);
        } catch (RuntimeException failure) {
          for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException labException) {
              throw labException;
            }
          }
          ApiException wrapped = ApiException.invalid("도구 실행에 실패했습니다.");
          wrapped.initCause(failure);
          throw wrapped;
        }
      }
    };
  }

  // 분석 프로필 요소가 정보이용자 접근 등급 안에 있는지 확인하는 메소드 (출처 원문 조회에서도 같은 기준을 쓴다)
  public static boolean isProfileElementVisible(String code, int maxAccessLevel) {
    return !SENSITIVE_PROFILE_CODES.contains(code) || maxAccessLevel >= SENSITIVE_PROFILE_LEVEL;
  }

  // 서버 도구 컨텍스트의 정보이용자 접근 등급을 확인하는 메소드
  private int maxAccessLevel(ToolContext toolContext) {
    if (toolContext == null || !(toolContext.getContext().get("maxAccessLevel") instanceof Integer level)
        || level < 1 || level > 4) {
      throw ApiException.invalid("도구 실행에 접근 등급이 필요합니다.");
    }
    return level;
  }

  // 답변 전 검색으로 이미 제공한 최근 원문 id를 서버 도구 컨텍스트에서 읽는 메소드 (없으면 빈 집합)
  private Set<String> knownSourceIds(ToolContext toolContext) {
    Set<String> known = new HashSet<String>();
    if (toolContext != null && toolContext.getContext().get("knownSourceIds") instanceof Set<?> ids) {
      for (Object id : ids) known.add(String.valueOf(id));
    }
    return known;
  }

  // 서버 도구 컨텍스트의 소유자를 확인하는 메소드
  private String owner(ToolContext toolContext) {
    if (toolContext == null || !(toolContext.getContext().get("ownerEmail") instanceof String ownerEmail)) {
      throw ApiException.invalid("도구 실행에 소유자 정보가 필요합니다.");
    }
    return ownerEmail;
  }
}
