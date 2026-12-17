package com.example.everme.conversation.support;

import com.example.everme.ai.AiSchemas;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.concurrent.CancellationException;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.method.MethodToolCallback;

import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.support.Catalog;
import com.example.everme.conversation.service.ConversationKnowledgeService;
import com.example.everme.clone.service.AnalysisService;

import com.example.everme.common.TextValidation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 서버가 선택한 소유자 범위를 도구에 고정하고 일반 기억·프로필 서비스를 호출한다.
@Component
public class CloneTools {
  // 필드
  // 도구 스키마·인자·결과는 단순 JSON이라 Spring 설정 없이 고정 ObjectMapper로 변환한다.
  private static final ObjectMapper TOOL_JSON = new ObjectMapper();
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CloneTools.class);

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
  private final ConversationKnowledgeService retrieval;

  // 생성자
  public CloneTools(
      AnalysisService analysis, Catalog catalog, AiSchemas schemas, ConversationKnowledgeService retrieval) {
    this.analysis = analysis;
    this.catalog = catalog;
    this.schemas = schemas;
    this.retrieval = retrieval;
  }

  // 소유자 분석 프로필의 언어·표현 점수로 AI 클론의 말투 카드(지시문 목록)를 만든다. 모든 답변에 쓴다.
  // 조회만 하는 getProfile을 쓴다(prepareProfileSnapshot은 회원 행을 잠그고 빈 프로필 행을 만들 수 있다).
  // 표현 방식은 기록 내용이 아니라 민감 요소가 아니므로 접근 등급과 관계없이 적용한다. 조회에 실패하면 말투 카드 없이 답한다.
  public List<String> getSpeakingStyleInstructions(String owner) {
    try {
      return SpeakingStyle.buildStyleInstructions(analysis.getProfile(owner));
    } catch (RuntimeException failure) {
      log.warn("clone_speaking_style_skipped reason={}", failure.getClass().getSimpleName());
      return List.of();
    }
  }

  // 정보이용자 접근 등급 이하의 최근 원문과 장기 기억을 검색하는 도구를 구성하는 메소드
  // knownSourceIds는 답변 전 검색으로 이미 제공한 최근 원문 id이며, 도구 결과에서 다시 싣지 않는다.
  public ToolCallback createMemorySearchTool(String owner, int maxAccessLevel, Set<String> knownSourceIds, SearchPlan plan) {
    return callback(
        owner,
        schemas.tool(
            "searchLongTermMemory",
            "현재 근거가 부족할 때 소유자의 최근 대화 원문과 장기 기억을 검색. "
                + "query와 keywords는 서버 searchPlan의 값을 그대로 사용한다.",
            Map.of("query", schemas.string(), "keywords", schemas.array(schemas.string(), 0, MAX_TOOL_KEYWORDS))),
        Map.of("ownerEmail", owner, "maxAccessLevel", maxAccessLevel, "knownSourceIds", Set.copyOf(knownSourceIds), "searchPlan", plan),
        String.class,
        List.class);
  }

  // 현재 정보이용자의 대화방 이력 검색 도구를 구성하는 메소드
  public ToolCallback createViewerHistorySearchTool(String owner, String viewer, Long session, SearchPlan plan) {
    return callback(
        owner,
        schemas.tool(
            "searchViewerHistory",
            "현재 대화 문맥과 요약에 없는 정보이용자 본인의 이전 대화를 현재 대화방에서 검색",
            Map.of("query", schemas.string())),
        Map.of("ownerEmail", owner, "viewerEmail", viewer, "sessionId", session, "searchPlan", plan),
        String.class);
  }

  @Tool(description = "정보이용자 본인의 현재 대화방 이력을 검색합니다. 소유자 사실 근거가 아닙니다.")
  public List<Object> searchViewerHistory(
      @ToolParam(description = "이전 대화 검색어") String query, ToolContext toolContext) {
    if (Boolean.TRUE.equals(toolContext.getContext().get("knowledgeEnabled")))
      return search(toolContext, query, List.of(), "ALL", "", true);
    TextValidation.text(query, 8000, "검색어");
    String owner = owner(toolContext);
    if (!(toolContext.getContext().get("viewerEmail") instanceof String viewer)
        || !(toolContext.getContext().get("sessionId") instanceof Long session)) {
      throw ApiException.badGateway("정보이용자 검색 범위가 필요합니다.");
    }
    List<Object> items = JsonUtils.array();
    // 과거 viewer 이력의 NULL 임베딩은 검색 시 현재 범위의 원문으로만 보완한다.
    retrieval.backfillViewerHistoryEmbeddings(owner, viewer, session);
    for (Document document : retrieval.searchViewerHistory(owner, viewer, session, query)) {
      Map<String, Object> item = JsonUtils.object();
      item.put("id", "viewer:" + document.getId());
      item.put("messageId", document.getId());
      item.put("sessionId", session.toString());
      item.put("content", document.getText());
      item.put("scope", "VIEWER_CONVERSATION");
      if (document.getScore() != null) item.put("similarity", document.getScore());
      items.add(item);
    }
    if (toolContext.getContext().get("knowledgeSession") instanceof KnowledgeToolSession sessionState) {
      for (Object item : items) sessionState.allow(JsonUtils.text(JsonUtils.path(item, "messageId")), true);
      sessionState.read(items);
    }
    return items;
  }

  // 보존용 혼합 검색이다. 활성 대화 경로는 아래의 단계별 도구만 사용한다.
  // 최근 원문은 route=SESSION_RAG, 장기 기억은 route=MEMORY로 구분한다.
  // 벡터 검색이 놓친 원문(긴 원문 속 특정 단어)은 keywords로 글자 포함 여부를 검색해 보완한다(하이브리드 검색).
  @Tool(description = "현재 근거가 부족할 때 소유자의 최근 대화 원문과 장기 기억을 검색합니다.")
  public List<Object> searchLongTermMemory(
      @ToolParam(description = "서버 searchPlan의 검색어") String query,
      @ToolParam(description = "서버 searchPlan의 키워드 최대 5개") List<String> keywords,
      ToolContext toolContext) {
    String owner = owner(toolContext);
    TextValidation.text(query, 8000, "검색어");
    int maxAccessLevel = maxAccessLevel(toolContext);
    boolean recent = toolContext.getContext().get("searchPlan") instanceof SearchPlan plan && "RECENT".equals(plan.scope());
    // 답변 전 검색으로 이미 준 원문과 이번 도구 결과끼리 중복되지 않게 이미 실은 id를 모은다.
    Set<String> seen = knownSourceIds(toolContext);
    List<Object> items = JsonUtils.array();
    int recentCount = 0;
    for (Document document : retrieval.searchOwnerMessages(owner, null, query, maxAccessLevel, recent)) {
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
    for (Map<String, Object> row : retrieval.searchOwnerMessagesByKeywords(owner, query, keywords, maxAccessLevel, KEYWORD_TOOL_LIMIT * 2, recent)) {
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
    Map<String, List<Map<String, Object>>> neighbors = retrieval.getNeighborOwnerMessages(owner, anchorIds, maxAccessLevel, seen);
    for (Object item : items) {
      List<Map<String, Object>> context = neighbors.get(JsonUtils.text(JsonUtils.path(item, "id")));
      if (context != null) JsonUtils.map(item).put("context", context);
    }
    for (Document document : recent ? List.<Document>of() : retrieval.searchArchivedMemories(owner, query, maxAccessLevel)) {
      Map<String, Object> meta = JsonUtils.map(JsonUtils.convert(TOOL_JSON, document.getMetadata()));
      Map<String, Object> item = JsonUtils.object();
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
    return items;
  }

  // 정보이용자 접근 등급으로 볼 수 있는 분석 프로필 요소만 조회하는 도구를 구성하는 메소드
  public ToolCallback createProfileElementScoresTool(String owner, int maxAccessLevel) {
    List<String> codes = new ArrayList<>();
    for (String code : catalog.getElementCodes()) if (isProfileElementVisible(code, maxAccessLevel)) codes.add(code);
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
      throw ApiException.badGateway("관련 프로필 요소는 1~20개만 조회할 수 있습니다.");
    }
    int maxAccessLevel = maxAccessLevel(toolContext);
    Map<String, Object> profile = JsonUtils.map(analysis.prepareProfileSnapshot(owner).get("elements"));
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

  // 도구 호출의 권한 범위는 모델 인자가 아니라 서버가 만든 컨텍스트로 고정한다.
  public KnowledgeToolSession createKnowledgeToolSession(String owner, String actor, Long sessionId, int level, boolean viewer, Supplier<SearchPlan> planFactory) {
    KnowledgeToolSession session = new KnowledgeToolSession(planFactory);
    log.info("knowledge_session req={} sessionId={} viewer={} level={} worker={}",
        com.example.everme.common.Log.requestNumber(), sessionId, viewer, level, Thread.currentThread().getName());
    Map<String, Object> scope = JsonUtils.object();
    scope.put("ownerEmail", owner); scope.put("actorEmail", actor); scope.put("maxAccessLevel", level);
    scope.put("viewerEmail", actor);
    scope.put("sessionId", sessionId); scope.put("knowledgeSession", session); scope.put("viewer", viewer);
    scope.put("knowledgeEnabled", retrieval.isKnowledgeSearchAvailable());
    session.registerTool(budgeted(callback(owner, schemas.tool("searchOwnerRecords", "소유자 전체 대화방의 최신 100쌍 원문과 연결 문맥을 검색한다. 인자 없이 호출하며 서버가 같은 검색어의 다음 페이지를 반환한다. 보완 검색어로 바뀌면 첫 페이지부터 시작한다. 원문을 확인하고 근거가 충분하면 답한다. 마지막 페이지 이후에는 검색을 중단한다.", Map.of()), scope,
        String.class), session, owner, actor, level));
    session.registerTool(budgeted(callback(owner, schemas.tool("readConversation", "검색 결과의 실제 문답 읽기. 처음에는 대상 문답과 필요한 직전 문맥만 읽고 생략·부정·후속 정정이 의심되면 범위를 확장한다. AI 발언은 질문 해석 문맥이며 사용자 사실이 아니다.",
        Map.of("messageId", schemas.string(), "beforePairs", schemas.integer(0, 5), "afterPairs", schemas.integer(0, 5))), scope,
        String.class, int.class, int.class), session, owner, actor, level));
    if (viewer) session.registerTool(budgeted(callback(owner, schemas.tool("searchViewerHistory", "현재 viewer 본인 대화방의 과거 대화 검색. 소유자 사실 근거가 아니다.",
        Map.of("query", schemas.string())), scope, String.class), session, owner, actor, level));
    session.registerTool(budgeted(createProfileElementScoresTool(owner, level), session, owner, actor, level));
    session.registerTool(budgeted(callback(owner, schemas.tool("requestLongTermMemory", "세션 검색·필요한 원문 확인 후에도 답변 근거가 부족할 때 이유를 적어 장기기억 단계 전환을 요청한다.",
        Map.of("reason", schemas.string())), scope, String.class), session, owner, actor, level));
    session.registerTool(budgeted(callback(owner, schemas.tool("searchLongTermMemory", "세션 근거가 부족할 때 기존 장기기억 저장소만 유사도 검색한다. 서버에 확정된 검색어를 사용한다.",
        Map.of()), scope), session, owner, actor, level));
    return session;
  }

  private ToolCallback budgeted(ToolCallback delegate, KnowledgeToolSession session, String owner, String actor, int level) {
    return new ToolCallback() {
      public ToolDefinition getToolDefinition() { return delegate.getToolDefinition(); }
      public String call(String input) {
        retrieval.requireAccess(owner, actor, level);
        String name = getToolDefinition().name();
        if (name.startsWith("search")) {
          SearchPlan plan = session.searchPlan();
          if (plan.needsClarification()) return "{\"unresolvedReference\":true,\"message\":\"검색 대상이 불명확합니다. 현재 문맥으로 답할 수 있으면 답하고, 별도 검색이 꼭 필요할 때만 대상을 되물으세요.\"}";
        }
        return session.invoke(name, input, () -> {
          try {
            return delegate.call(input);
          } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
              if (cause instanceof CancellationException cancelled) throw cancelled;
              if (cause instanceof ApiException denied && denied.status() < 500) throw denied;
            }
            Throwable root = failure;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            log.warn("knowledge_tool_failed req={} tool={} argumentHash={} reason={} status={} message={} rootType={}",
                com.example.everme.common.Log.requestNumber(), name, com.example.everme.common.Log.fingerprint(input),
                failure.getClass().getSimpleName(), failure instanceof ApiException api ? api.status() : 0,
                failure instanceof ApiException ? failure.getMessage() : "tool_execution_failed", root.getClass().getSimpleName());
            log.debug("knowledge_tool_exception req={} tool={}", com.example.everme.common.Log.requestNumber(), name, failure);
            if (failure instanceof ApiException && List.of("검색 커서가 유효하지 않습니다.", "허용되지 않은 도구 인자입니다.",
                "도구 인자 JSON 오류입니다.", "도구 인자는 객체여야 합니다.").contains(failure.getMessage())) {
                return "{\"failed\":true,\"invalidArguments\":true,\"message\":\"도구 스키마의 인자만 사용하세요. searchOwnerRecords는 인자 없이 호출하며 서버가 다음 페이지를 선택합니다.\"}";
            }
            return "{\"failed\":true,\"message\":\"검색을 완료하지 못했습니다. 기록이 없다고 단정하지 말고 확인 범위의 한계를 안내하세요.\"}";
          }
        });
      }
    };
  }

  @Tool(description = "허용된 소유자 원문과 문맥 검색 문서를 검색합니다.")
  public List<Object> searchOwnerRecords(String cursor, ToolContext context) {
    KnowledgeToolSession session = (KnowledgeToolSession) context.getContext().get("knowledgeSession");
    List<Object> items;
    String query = session.searchPlan().query();
    if (Boolean.TRUE.equals(context.getContext().get("knowledgeEnabled"))) {
      items = search(context, query, List.of(), "RECENT", cursor, false);
    } else {
      items = new ArrayList<>();
      if (!cursor.isBlank()) return items;
      for (Document document : retrieval.searchOwnerMessages(owner(context), null, query, maxAccessLevel(context), true)) {
        List<Object> window = retrieval.getConversationWindow(owner(context), (String) context.getContext().get("actorEmail"),
            false, maxAccessLevel(context), Long.valueOf(document.getId()), 1, 0);
        for (Object item : window) {
          String id = JsonUtils.text(JsonUtils.path(item, "messageId"));
          if (!id.isBlank() && !session.seen(id)) items.add(item);
        }
        session.read(window);
      }
    }
    List<Object> visible = new ArrayList<>();
    for (Object item : items) if (!session.excludes(JsonUtils.path(item, "sessionId"))) visible.add(item);
    items = visible;
    items = completeOwnerToolSources(context, items, null);
    for (Object item : items) {
      String id = JsonUtils.text(JsonUtils.path(item, "messageId"));
      if (!id.isBlank()) session.allow(id, false);
    }
    session.searchedOwner(items);
    List<Object> complete = new ArrayList<>();
    for (Object item : items) if (!JsonUtils.bool(JsonUtils.path(item, "requiresRead"))) complete.add(item);
    session.read(complete);
    log.info("owner_search_result req={} sessionId={} knowledgeEnabled={} ids={}",
        com.example.everme.common.Log.requestNumber(), context.getContext().get("sessionId"),
        context.getContext().get("knowledgeEnabled"), items.stream().map(item -> JsonUtils.text(JsonUtils.path(item, "id"))).toList());
    return items;
  }

  @Tool(description = "세션 검색 근거 부족 사유를 확인하고 장기기억 검색을 허용합니다.")
  public Map<String, Object> requestLongTermMemory(String reason, ToolContext context) {
    return ((KnowledgeToolSession) context.getContext().get("knowledgeSession")).requestArchive(reason);
  }

  // 기존 혼합 검색 메소드는 보존하고 활성 도구는 이 저장소 전용 메소드에 연결한다.
  @Tool(description = "서버가 허용한 단계에서 장기기억 저장소만 검색합니다.")
  public List<Object> searchLongTermMemory(ToolContext context) {
    KnowledgeToolSession session = (KnowledgeToolSession) context.getContext().get("knowledgeSession");
    List<Object> items = retrieval.searchVerifiedArchivedMemories(owner(context),
        (String) context.getContext().get("actorEmail"), session.searchPlan().query(), maxAccessLevel(context), session);
    List<String> anchors = items.stream().map(item -> JsonUtils.text(JsonUtils.path(item, "id")))
        .filter(id -> id.startsWith("memory:")).toList();
    items = completeOwnerToolSources(context, items, anchors);
    session.read(items);
    return items;
  }

  private List<Object> search(ToolContext context, String query, List<String> keywords, String scope, String cursor, boolean viewer) {
    if (!List.of("RECENT", "ALL").contains(scope)) throw ApiException.badGateway("검색 범위를 확인해 주세요.");
    KnowledgeToolSession session = (KnowledgeToolSession) context.getContext().get("knowledgeSession");
    String key = JsonUtils.write(TOOL_JSON, List.of(viewer, query, keywords, scope));
    int offset = session.resolveCursorOffset(cursor, key);
    log.info("knowledge_search req={} viewer={} level={} queryHash={} scope={} offset={} cursorHash={}",
        com.example.everme.common.Log.requestNumber(), viewer, maxAccessLevel(context),
        com.example.everme.common.Log.fingerprint(query), scope, offset, com.example.everme.common.Log.fingerprint(cursor == null ? "" : cursor));
    String owner = owner(context), actor = (String) context.getContext().get("actorEmail");
    Long viewerSession = viewer ? (Long) context.getContext().get("sessionId") : null;
    List<Map<String, Object>> rows = retrieval.searchRecords(owner, actor, viewerSession, maxAccessLevel(context), query, keywords, "RECENT".equals(scope), offset);
    List<Object> items = JsonUtils.array();
    // 대변인 세션은 문맥 문서의 출처 문답을 같은 결과에 실어 readConversation 왕복을 줄인다. 소유자 대화는 기존 동작 그대로다.
    boolean inlineSources = Boolean.TRUE.equals(context.getContext().get("viewer"));
    Set<String> listed = new HashSet<>();
    for (Map<String, Object> row : rows.subList(0, Math.min(rows.size(), 8)))
      if (!"CONTEXTUAL".equals(row.get("kind"))) listed.add(String.valueOf(row.get("id")));
    List<Object> inlined = JsonUtils.array();
    for (int i = 0; i < Math.min(rows.size(), 8); i++) {
      Map<String, Object> row = rows.get(i), item = JsonUtils.object();
      String id = String.valueOf(row.get("id"));
      item.put("id", viewer ? "viewer:" + id : id); item.put("sessionId", String.valueOf(row.get("session_id")));
      item.put("content", row.get("content")); item.put("similarity", row.get("similarity"));
      item.put("scope", viewer ? "VIEWER_CONVERSATION" : "OWNER_FACT");
      if ("CONTEXTUAL".equals(row.get("kind"))) {
        item.put("requiresRead", true);
        List<Object> sources;
        try { sources = JsonUtils.list(TOOL_JSON.readValue(String.valueOf(row.get("sources")), Object.class)); }
        catch (Exception failure) { throw ApiException.badGateway("검색 문서의 근거를 읽지 못했습니다."); }
        List<String> ids = new ArrayList<>();
        for (Object source : sources) {
          String sourceId = JsonUtils.text(JsonUtils.path(source, "message_id")); ids.add(viewer ? "viewer:" + sourceId : sourceId); session.allow(sourceId, viewer);
        }
        item.put("messageIds", ids);
        if (inlineSources) inlineSourcePairs(context, viewer, id, ids, listed, inlined);
      } else {
        item.put("messageId", id); item.put("userText", row.get("user_text")); item.put("assistantText", row.get("assistant_text"));
        // AI 응답 전체를 검색하되 사실 검증에 제공하는 content는 사용자 발화다.
        item.put("content", row.get("user_text")); session.allow(id, viewer);
      }
      boolean truncated = false;
      for (String field : List.of("content", "userText", "assistantText")) {
        String text = JsonUtils.text(item.get(field));
        int limit = "CONTEXTUAL".equals(row.get("kind")) ? 1200 : "assistantText".equals(field) ? 300 : 600;
        if (text.codePointCount(0, text.length()) > limit) {
          item.put(field, text.substring(0, text.offsetByCodePoints(0, limit)));
          truncated = true;
        }
      }
      if (truncated) { item.put("truncated", true); item.put("requiresRead", true); }
      if (!viewer && !"CONTEXTUAL".equals(row.get("kind")) && JsonUtils.text(item.get("userText")).length() <= 30) {
        item.put("requiresRead", true);
        // 대변인 세션은 짧은 대답을 이끈 직전 문답을 같이 실어 readConversation(직전 1쌍)과 같은 결과를 왕복 없이 준다.
        if (inlineSources && !truncated) inlinePreviousPair(context, item, id, listed, inlined);
      }
      items.add(item);
    }
    items.addAll(inlined);
    if (!inlined.isEmpty())
      log.info("knowledge_inline req={} pairs={}", Log.requestNumber(), inlined.size());
    if (rows.size() > 8) {
        String nextCursor = session.createCursor(key, offset + 8);
        items.add(Map.of("nextCursor", nextCursor, "hasNext", true));
        log.info("knowledge_cursor req={} outcome=created offset={} cursorHash={}",
            com.example.everme.common.Log.requestNumber(), offset + 8, com.example.everme.common.Log.fingerprint(nextCursor));
    }
    log.info("knowledge_search_result req={} offset={} rows={} hasNext={} records={}",
        com.example.everme.common.Log.requestNumber(), offset, rows.size(), rows.size() > 8,
        items.stream().map(item -> List.of(JsonUtils.text(JsonUtils.path(item, "id")),
            JsonUtils.text(JsonUtils.path(item, "similarity")), JsonUtils.bool(JsonUtils.path(item, "requiresRead")))).toList());
    return items;
  }

  // 검색 순위가 높은 문서부터 출처 문답 전체를 붙인다(검색 한 번에 30쌍까지). 문서의 출처는 같은 대화의 연속 구간이라
  // 앞뒤 5쌍 창(최대 11쌍)으로 묶어 문서당 3번까지 읽는다. 길면 원문 행과 같은 기준으로 자르고 readConversation 대상으로 남긴다.
  // 짧은 대답 원문의 직전 1쌍을 readConversation(beforePairs=1)과 같은 관계(contextIds·contextOf·position)로 붙이고,
  // 원문 자체는 해석 문맥이 갖춰졌으므로 읽기 필수를 푼다. 직전 문답이 접근 등급 밖이면 읽기 필수로 남긴다.
  // 대화의 첫 문답은 읽어도 더 나올 직전 문답이 없으므로 읽기 필수를 푼다. 남겨 두면 읽기 대기가 장기기억 전환을 막는다.
  private void inlinePreviousPair(ToolContext context, Map<String, Object> item, String id, Set<String> listed, List<Object> inlined) {
    List<Object> window = retrieval.getConversationWindow(owner(context), (String) context.getContext().get("actorEmail"), false,
        maxAccessLevel(context), Long.valueOf(id), 1, 0);
    Map<String, Object> anchor = null;
    for (Object pair : window) if (id.equals(JsonUtils.text(JsonUtils.path(pair, "messageId")))) anchor = JsonUtils.map(pair);
    if (anchor == null) return;
    if (JsonUtils.list(anchor.get("contextIds")).isEmpty()) {
      boolean restricted = window.stream().anyMatch(pair -> JsonUtils.bool(JsonUtils.path(pair, "restricted")));
      if (!restricted) {
        item.remove("requiresRead");
        log.info("knowledge_inline req={} messageId={} firstPair=true", Log.requestNumber(), id);
      }
      return;
    }
    item.put("contextIds", anchor.get("contextIds"));
    item.remove("requiresRead");
    for (Object pair : window) {
      String sourceId = JsonUtils.text(JsonUtils.path(pair, "messageId"));
      if (sourceId.isEmpty() || sourceId.equals(id) || !listed.add(sourceId)) continue;
      inlined.add(pair);
    }
  }

  private void inlineSourcePairs(ToolContext context, boolean viewer, String documentId,
      List<String> messageIds, Set<String> listed, List<Object> inlined) {
    String owner = owner(context), actor = (String) context.getContext().get("actorEmail");
    List<String> pending = new ArrayList<>();
    for (String messageId : messageIds) {
      String sourceId = messageId.replaceFirst("^viewer:", "");
      if (sourceId.matches("\\d+") && !listed.contains(sourceId) && !pending.contains(sourceId)) pending.add(sourceId);
    }
    for (int reads = 0; reads < 3 && !pending.isEmpty() && inlined.size() < 30; reads++) {
      String anchor = pending.get(Math.min(5, pending.size() - 1));
      List<Object> window = retrieval.getConversationWindow(owner, actor, viewer, maxAccessLevel(context), Long.valueOf(anchor), 5, 5);
      // 창이 첫 출처에 닿지 않아도(다른 대화 등) 다음 창으로 넘어가도록 기준 출처는 처리한 것으로 본다.
      pending.remove(anchor);
      for (Object pair : window) {
        String sourceId = JsonUtils.text(JsonUtils.path(pair, "messageId"));
        if (inlined.size() >= 30) break;
        if (sourceId.isEmpty() || listed.contains(sourceId)) continue;
        if (!sourceId.equals(anchor) && !pending.remove(sourceId)) continue;
        listed.add(sourceId);
        Map<String, Object> item = new LinkedHashMap<>(JsonUtils.map(pair));
        // 창 기준 원문과의 앞뒤 관계(contextOf·position·contextIds)는 묶어 읽으려고 고른 기준이라 근거 관계로 남기지 않는다.
        item.keySet().removeAll(List.of("contextOf", "position", "contextIds"));
        item.put("fromDocument", documentId);
        boolean truncated = false;
        for (String field : List.of("content", "userText", "assistantText")) {
          String text = JsonUtils.text(item.get(field));
          int limit = "assistantText".equals(field) ? 300 : 600;
          if (text.codePointCount(0, text.length()) > limit) {
            item.put(field, text.substring(0, text.offsetByCodePoints(0, limit)));
            truncated = true;
          }
        }
        if (truncated) { item.put("truncated", true); item.put("requiresRead", true); }
        inlined.add(item);
      }
    }
  }

  @Tool(description = "검색된 원문 위치에서 양쪽 화자의 실제 문답을 확인합니다.")
  public List<Object> readConversation(String messageId, int beforePairs, int afterPairs, ToolContext context) {
    log.info("knowledge_read req={} messageId={} beforePairs={} effectiveBeforePairs={} afterPairs={}",
        com.example.everme.common.Log.requestNumber(), messageId, beforePairs, Math.max(1, beforePairs), afterPairs);
    KnowledgeToolSession session = (KnowledgeToolSession) context.getContext().get("knowledgeSession");
    boolean viewer = messageId.startsWith("viewer:");
    String id = messageId.replaceFirst("^viewer:", "");
    if (!session.canRead(id, viewer)) {
      // 대변인 세션은 성향 근거 sourceIds처럼 검색 밖에서 본 id를 읽으려 해도 답변 전체를 실패시키지 않고 안내만 돌려준다.
      // 거절 범위는 그대로다(소유자 대화는 기존처럼 오류).
      if (!Boolean.TRUE.equals(context.getContext().get("viewer")))
        throw ApiException.badGateway("검색 결과로 확인한 원문만 읽을 수 있습니다.");
      org.slf4j.LoggerFactory.getLogger(CloneTools.class).warn("knowledge_read_refused req={} messageId={}", Log.requestNumber(), messageId);
      return List.of(Map.of("refused", true, "messageId", messageId,
          "message", "검색 결과로 찾은 원문만 읽을 수 있습니다. 필요하면 searchOwnerRecords로 먼저 찾거나 확인한 근거로 답하세요."));
    }
    List<Object> items = retrieval.getConversationWindow(owner(context), (String) context.getContext().get("actorEmail"), viewer,
        maxAccessLevel(context), Long.valueOf(id), Math.max(1, beforePairs), afterPairs);
    if (!viewer) items = completeOwnerToolSources(context, items, List.of(id));
    for (Object item : items) {
      String nextId = JsonUtils.text(JsonUtils.path(item, "messageId"));
      if (!nextId.isEmpty()) session.allow(nextId, viewer);
    }
    session.read(items);
    log.info("knowledge_read_result req={} messageId={} ids={} restrictedCount={}",
        com.example.everme.common.Log.requestNumber(), messageId,
        items.stream().map(item -> JsonUtils.text(JsonUtils.path(item, "id"))).toList(),
        items.stream().filter(item -> JsonUtils.bool(JsonUtils.path(item, "restricted"))).count());
    return items;
  }

    // 검색·읽기 결과를 모델에 반환하기 전에 실제 문맥 원문을 보완하고 인용 가능한 ID로 등록한다.
    private List<Object> completeOwnerToolSources(ToolContext context, List<Object> items, List<String> anchorIds) {
        KnowledgeToolSession session = (KnowledgeToolSession) context.getContext().get("knowledgeSession");
        List<Object> snapshots = new ArrayList<>();
        List<Object> anchors = new ArrayList<>();
        Map<String, String> aliases = new LinkedHashMap<>();
        for (Object value : items) {
            String id = JsonUtils.text(JsonUtils.path(value, "id"));
            String sourceId = JsonUtils.text(JsonUtils.path(value, "messageId"));
            if (id.isBlank() || sourceId.isBlank() || id.startsWith("viewer:")
                || JsonUtils.bool(JsonUtils.path(value, "requiresRead")) || session.excludes(JsonUtils.path(value, "sessionId")))
                continue;
            String canonical = session.seen(sourceId) ? session.canonicalId(sourceId) : id;
            aliases.put(id, canonical);
            aliases.put(sourceId, canonical);
            Map<String, Object> source = JsonUtils.copy(JsonUtils.map(value));
            source.put("id", canonical);
            source.put("type", canonical.startsWith("memory:") ? "MEMORY" : "SESSION_RAG");
            snapshots.add(source);
            if (anchorIds == null || anchorIds.contains(id) || anchorIds.contains(sourceId)) anchors.add(canonical);
        }
        if (snapshots.isEmpty()) return items;
        for (Object value : snapshots) {
            Map<String, Object> source = JsonUtils.map(value);
            List<Object> related = new ArrayList<>();
            for (Object idValue : JsonUtils.list(source.get("contextIds"))) {
                String id = JsonUtils.text(idValue);
                related.add(aliases.getOrDefault(id, session.canonicalId(id)));
            }
            source.put("contextIds", related);
            String contextOf = JsonUtils.text(source.get("contextOf"));
            if (!contextOf.isBlank()) source.put("contextOf", aliases.getOrDefault(contextOf, session.canonicalId(contextOf)));
        }
        List<Object> completed = retrieval.completeSearchSources(owner(context),
            (String) context.getContext().get("actorEmail"), maxAccessLevel(context), snapshots, anchors);
        Map<String, Object> byId = new LinkedHashMap<>();
        for (Object value : completed) {
            Map<String, Object> source = JsonUtils.map(value);
            String sourceId = JsonUtils.text(JsonUtils.path(value, "messageId"));
            String id = JsonUtils.text(source.get("id"));
            String canonical = session.seen(sourceId) ? session.canonicalId(sourceId) : id;
            aliases.put(id, canonical);
            source.put("id", canonical);
            source.put("type", canonical.startsWith("memory:") ? "MEMORY" : "SESSION_RAG");
            if (!sourceId.isBlank()) session.allow(sourceId, false);
            byId.put(canonical, value);
        }
        for (Object value : byId.values()) {
            Map<String, Object> source = JsonUtils.map(value);
            Set<String> related = new java.util.LinkedHashSet<>();
            for (Object idValue : JsonUtils.list(source.get("contextIds"))) {
                String id = JsonUtils.text(idValue);
                String canonical = aliases.getOrDefault(id, session.canonicalId(id));
                if (!canonical.equals(source.get("id"))) related.add(canonical);
            }
            source.put("contextIds", new ArrayList<>(related));
            String contextOf = JsonUtils.text(source.get("contextOf"));
            if (!contextOf.isBlank()) source.put("contextOf", aliases.getOrDefault(contextOf, session.canonicalId(contextOf)));
        }
        List<Object> result = new ArrayList<>();
        for (Object value : items) {
            String id = JsonUtils.text(JsonUtils.path(value, "id"));
            String canonical = aliases.getOrDefault(id, id);
            Object verified = byId.remove(canonical);
            if (verified != null) result.add(verified);
            else if (!aliases.containsKey(id)) result.add(value);
        }
        result.addAll(byId.values());
        session.read(completed);
        log.info("knowledge_tool_sources req={} anchors={} inputCount={} outputCount={} sourceIds={}",
            com.example.everme.common.Log.requestNumber(), anchors, items.size(), result.size(),
            completed.stream().map(item -> JsonUtils.text(JsonUtils.path(item, "id"))).toList());
        return result;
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
          throw ApiException.badGateway("도구 인자 JSON 오류입니다.");
        }
        if (!JsonUtils.isMap(args)) {
          throw ApiException.badGateway("도구 인자는 객체여야 합니다.");
        }
        for (String field : JsonUtils.map(args).keySet()) {
          if (!properties.containsKey(field)) {
            throw ApiException.badGateway("허용되지 않은 도구 인자입니다.");
          }
        }
        if (scope.get("searchPlan") instanceof SearchPlan plan) {
          if (plan.needsClarification()) throw ApiException.badGateway("질문 대상 확인이 필요합니다.");
          args = plan.bind(definition.name(), JsonUtils.map(args));
          input = JsonUtils.write(TOOL_JSON, args);
        }
        // 모델에게 페이지 번호를 받지 않고 질문·검색어별 다음 위치를 주입한다.
        if ("searchOwnerRecords".equals(definition.name())
                && scope.get("knowledgeSession") instanceof KnowledgeToolSession session) {
            Map<String, Object> bound = new LinkedHashMap<>(JsonUtils.map(args));
            bound.put("cursor", session.nextSearchCursor(definition.name()));
            input = JsonUtils.write(TOOL_JSON, bound);
        }
        // 본인 이력 검색도 질문만으로 생성한 검색어를 공유하고 키워드는 사용하지 않는다.
        if ("searchViewerHistory".equals(definition.name()) && scope.get("knowledgeSession") instanceof KnowledgeToolSession session) {
          Map<String, Object> bound = new LinkedHashMap<>(JsonUtils.map(args));
          bound.put("query", session.searchPlan().query());
          input = JsonUtils.write(TOOL_JSON, bound);
        }
        try {
          return delegate.call(input, toolContext);
        } catch (RuntimeException failure) {
          for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof CancellationException cancelled) throw cancelled;
            if (cause instanceof ApiException labException) {
              throw labException;
            }
          }
          ApiException wrapped = ApiException.badGateway("도구 실행에 실패했습니다.");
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
      throw ApiException.badGateway("도구 실행에 접근 등급이 필요합니다.");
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
      throw ApiException.badGateway("도구 실행에 소유자 정보가 필요합니다.");
    }
    return ownerEmail;
  }
}
