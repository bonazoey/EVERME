package com.example.everme.conversation.support;

import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.exception.ApiException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.ai.tool.ToolCallback;

// 한 질문의 검색 단계·예산·권한 있는 원문 읽기·검색 조건을 서버에서 관리한다.
public final class KnowledgeToolSession {
    public static final int TOOL_CALL_LIMIT = 20;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(KnowledgeToolSession.class);
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
  private final Map<String, ToolCallback> tools = new LinkedHashMap<>();
  private final Map<String, String> cache = new HashMap<>();
    private final Map<String, String> nextSearchCursors = new HashMap<>();
    private final Set<String> completedSearches = new HashSet<>();
  private final Map<String, Map<String, Object>> cursors = new HashMap<>();
  private final Set<String> readable = new HashSet<>();
  private final Map<String, String> seenSources = new HashMap<>();
  private final Map<String, Set<String>> pendingReads = new LinkedHashMap<>();
  private final Supplier<SearchPlan> planFactory;
  private SearchPlan plan;
  private boolean sessionSearched;
  private boolean ownerResultsFound;
  private boolean archiveOpen;
  private int calls;
  private int sessionCalls;
  private int searches;
  private Long excludedSession;
  private final long startedAt = System.nanoTime();

  public KnowledgeToolSession(Supplier<SearchPlan> planFactory) { this.planFactory = planFactory; }
  public SearchPlan existingPlan() { return plan; }
  public void excludeSession(Long sessionId) { excludedSession = sessionId; }
  public boolean excludes(Object sessionId) {
    return excludedSession != null && excludedSession.toString().equals(JsonUtils.text(sessionId));
  }
  public SearchPlan searchPlan() {
    if (plan == null) plan = planFactory.get();
    return plan;
  }
  public void registerTool(ToolCallback tool) { tools.put(tool.getToolDefinition().name(), tool); }
  public boolean isBudgetExhausted() { return calls >= TOOL_CALL_LIMIT || System.nanoTime() - startedAt > 120_000_000_000L; }

    public void logSummary() {
        log.info("knowledge_session_summary req={} calls={} limit={} sessionCalls={} searches={} pendingReads={} stage={} exhausted={} elapsedMs={}",
            Log.requestNumber(), calls, TOOL_CALL_LIMIT, sessionCalls, searches, pendingReads.size(),
            archiveOpen ? "ARCHIVE" : "SESSION", isBudgetExhausted(), (System.nanoTime() - startedAt) / 1_000_000);
    }

  // 최초에는 장기기억 도구를 숨긴다. 전환 도구는 세션 검색과 필요한 원문 확인 후에만 노출한다.
  public Map<String, ToolCallback> tools() {
    Map<String, ToolCallback> available = new LinkedHashMap<>();
    if (isBudgetExhausted()) return available;
    for (Map.Entry<String, ToolCallback> entry : tools.entrySet()) {
      String name = entry.getKey();
      if ("searchOwnerRecords".equals(name) && plan != null && completedSearches.contains(searchPageKey(name))) continue;
      if ("searchLongTermMemory".equals(name) && !archiveOpen) continue;
      if ("requestLongTermMemory".equals(name)) {
        if (!sessionSearched || archiveOpen || !pendingReads.isEmpty()) continue;
      }
      if (plan != null && plan.needsClarification() && name.startsWith("search")) continue;
      available.put(name, entry.getValue());
    }
    return available;
  }

  public String invoke(String name, String arguments, Supplier<String> action) {
    if (isBudgetExhausted()) {
        log.info("knowledge_tool req={} tool={} outcome=limited calls={} sessionCalls={} searches={}",
            Log.requestNumber(), name, calls, sessionCalls, searches);
        return "{\"limited\":true,\"message\":\"검색 예산을 사용했습니다. 확인한 근거와 한계로 답하세요.\"}";
    }
    // 모델의 실제 호출 횟수를 관찰하기 위해 캐시·전환 요청도 전체 한도에 포함한다.
    calls++;
    if (!archiveOpen) sessionCalls++;
    if ("searchLongTermMemory".equals(name) && !archiveOpen) {
      log.warn("knowledge_tool req={} tool={} outcome=stage_denied", Log.requestNumber(), name);
      throw ApiException.badGateway("세션 검색을 거친 뒤에만 장기기억을 검색할 수 있습니다.");
    }
    if ("searchOwnerRecords".equals(name) && completedSearches.contains(searchPageKey(name))) {
        return "[{\"searchComplete\":true,\"hasNext\":false}]";
    }
    String normalized = arguments;
    try {
        normalized = JSON.writeValueAsString(JSON.readValue(arguments, java.util.TreeMap.class));
    } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
        // 잘못된 JSON은 기존 도구 인자 검증에서 처리한다.
    }
    if ("searchOwnerRecords".equals(name)) normalized = nextSearchCursor(name);
    // 재검색은 인자가 같아도 검색어가 다르면 이전 검색 캐시를 사용하지 않는다.
    String key = name + ":" + normalized + (name.startsWith("search") ? ":" + searchPlan().query() : "");
    if (cache.containsKey(key)) {
        log.info("knowledge_tool req={} tool={} outcome=cache_hit calls={} argumentHash={}", Log.requestNumber(), name, calls, Log.fingerprint(arguments));
        return cache.get(key);
    }
    boolean transition = "requestLongTermMemory".equals(name);
    if (!transition) {
      if (name.startsWith("search")) searches++;
    }
    long start = System.nanoTime();
    String result;
    try {
        result = action.get();
    } catch (RuntimeException failure) {
        log.warn("knowledge_tool req={} tool={} outcome={} reason={} elapsedMs={}", Log.requestNumber(), name,
            failure instanceof java.util.concurrent.CancellationException ? "cancelled" : "exception",
            failure.getClass().getSimpleName(), (System.nanoTime() - start) / 1_000_000);
        throw failure;
    }
    if (!"searchOwnerRecords".equals(name) || !result.contains("\"failed\":true")) cache.put(key, result);
    if ("searchOwnerRecords".equals(name) && !result.contains("\"failed\":true")) completeSearchPage(name, result);
    // 검증에서 거절되어 조회하지 않은 호출은 검색 횟수만 돌려준다. 전체 호출 제한은 유지한다.
    if (name.startsWith("search") && result.contains("\"invalidArguments\":true")) searches--;
    org.slf4j.LoggerFactory.getLogger(KnowledgeToolSession.class).info(
        "knowledge_tool req={} tool={} outcome={} argumentHash={} stage={} calls={} searches={} pendingReads={} elapsedMs={}",
        Log.requestNumber(), name, result.contains("\"failed\":true") ? "failed" : "returned", Log.fingerprint(arguments),
        archiveOpen ? "ARCHIVE" : "SESSION", calls, searches, pendingReads.size(),
        (System.nanoTime() - start) / 1_000_000);
    return result;
  }

    // 검색 위치는 질문 안에서도 검색어·도구별로 분리한다. 보완 검색어는 첫 페이지에서 시작한다.
    private String searchPageKey(String name) {
        return JsonUtils.write(JSON, List.of(name, searchPlan().query()));
    }

    public String nextSearchCursor(String name) {
        return nextSearchCursors.getOrDefault(searchPageKey(name), "");
    }

    private void completeSearchPage(String name, String result) {
        try {
            Object parsed = JSON.readValue(result, Object.class);
            if (!(parsed instanceof List<?> items)) return;
            String next = "";
            for (Object item : items) {
                next = JsonUtils.text(JsonUtils.path(item, "nextCursor"));
                if (!next.isBlank()) break;
            }
            String key = searchPageKey(name);
            nextSearchCursors.put(key, next);
            if (next.isBlank()) completedSearches.add(key);
            log.info("knowledge_page req={} tool={} queryHash={} hasNext={}",
                Log.requestNumber(), name, Log.fingerprint(searchPlan().query()), !next.isBlank());
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // 오류 응답은 페이지를 소비하지 않는다.
        }
    }

  public void searchedOwner(List<Object> results) {
    sessionSearched = true;
    if (results.isEmpty() && !ownerResultsFound) {
        archiveOpen = true;
        log.info("knowledge_transition req={} allowed=true reason=empty_session_results", Log.requestNumber());
    }
    if (!results.isEmpty()) ownerResultsFound = true;
    for (Object value : results) {
      if (!JsonUtils.bool(JsonUtils.path(value, "requiresRead"))) continue;
      Set<String> ids = new HashSet<>();
      for (Object id : JsonUtils.list(JsonUtils.path(value, "messageIds"))) ids.add(JsonUtils.text(id));
      String id = JsonUtils.text(JsonUtils.path(value, "messageId"));
      if (!id.isBlank()) ids.add(id);
      if (!ids.isEmpty()) pendingReads.put(JsonUtils.text(JsonUtils.path(value, "id")), ids);
    }
  }

  public Map<String, Object> requestArchive(String reason) {
    log.info("knowledge_transition req={} sessionSearched={} pendingReadIds={} reasonHash={} reasonLength={} allowed={}",
        Log.requestNumber(), sessionSearched, pendingReads.keySet(), Log.fingerprint(reason == null ? "" : reason),
        reason == null ? 0 : reason.length(), sessionSearched && pendingReads.isEmpty() && reason != null && !reason.isBlank() && reason.length() <= 1000);
    if (!sessionSearched || !pendingReads.isEmpty())
      return Map.of("allowed", false, "message", "세션 검색 결과의 후보 문서와 잘린 원문을 먼저 확인하세요.");
    if (reason == null || reason.isBlank() || reason.length() > 1000)
      return Map.of("allowed", false, "message", "세션 검색으로 부족한 이유를 적어 주세요.");
    archiveOpen = true;
    return Map.of("allowed", true, "message", "세션 근거 부족으로 장기기억 검색을 허용합니다.");
  }

  // 문맥 문서는 실제 읽은 원문 위치가 하나 이상 확인돼야 후보 확인을 마친 것으로 본다.
  public void read(List<Object> items) {
    Set<String> ids = new HashSet<>();
    for (Object item : items) {
      String id = JsonUtils.text(JsonUtils.path(item, "id"));
      if (id.isBlank()) continue;
      ids.add(id);
      String sourceId = JsonUtils.text(JsonUtils.path(item, "messageId"));
      if (!sourceId.isBlank()) {
          seenSources.putIfAbsent(sourceId, id);
          ids.add(id.startsWith("viewer:") ? "viewer:" + sourceId : sourceId);
      }
    }
    Set<String> completed = new HashSet<>();
    for (Map.Entry<String, Set<String>> entry : pendingReads.entrySet()) {
      for (String id : entry.getValue()) if (ids.contains(id)) { completed.add(entry.getKey()); break; }
    }
    for (String id : completed) pendingReads.remove(id);
  }

  public boolean seen(String sourceId) { return seenSources.containsKey(sourceId); }
  public String canonicalId(String sourceId) { return seenSources.getOrDefault(sourceId, sourceId); }
  public void allow(String id, boolean viewer) { readable.add((viewer ? "viewer:" : "owner:") + id); }
  public boolean canRead(String id, boolean viewer) { return readable.contains((viewer ? "viewer:" : "owner:") + id); }

  public String createCursor(String queryKey, int offset) {
    String token = UUID.randomUUID().toString();
    cursors.put(token, Map.of("query", queryKey, "offset", offset));
    return token;
  }
  public int resolveCursorOffset(String cursor, String queryKey) {
    if (cursor == null || cursor.isBlank()) return 0;
    Map<String, Object> page = cursors.get(cursor);
    if (page == null || !queryKey.equals(page.get("query"))) {
        log.warn("knowledge_cursor req={} outcome=invalid cursorHash={} known={} queryMatches={}",
            Log.requestNumber(), Log.fingerprint(cursor), page != null, page != null && queryKey.equals(page.get("query")));
        throw ApiException.badGateway("검색 커서가 유효하지 않습니다.");
    }
    return (Integer) page.get("offset");
  }
}
