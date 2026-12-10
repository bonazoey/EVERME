package com.example.everme.conversation.support;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.conversation.prompt.KnowledgePrompts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// 현재 질문만으로 만든 검색 조건을 한 요청 동안 고정한다. 답변 모델의 도구 인자는 검색 조건을 바꾸지 못한다.
public final class SearchPlan {
  private static final Logger log = LoggerFactory.getLogger(SearchPlan.class);
  private final String query;
  private final List<String> keywords;
  private final String scope;
  private final boolean clarification;
  private long inputTokens;
  private long outputTokens;
  private long cachedTokens;
  private int retries;
  private long elapsedMs;

  private SearchPlan(String query, List<String> keywords, String scope, boolean clarification) {
    this.query = query;
    this.keywords = List.copyOf(keywords);
    this.scope = scope;
    this.clarification = clarification;
  }

  public String query() { return query; }
  public List<String> keywords() { return keywords; }
  public String scope() { return scope; }
  public boolean needsClarification() { return clarification; }
  public long inputTokens() { return inputTokens; }
  public long outputTokens() { return outputTokens; }
  public long cachedTokens() { return cachedTokens; }
  public int retries() { return retries; }
  public long elapsedMs() { return elapsedMs; }

  public Map<String, Object> modelInput() {
    return Map.of("query", query, "keywords", keywords, "scope", scope, "unresolvedReference", clarification);
  }

  // 모델 인자를 검증한 뒤 실행 직전에 고정 조건으로 덮어쓴다. 원문 읽기와 페이지 커서는 건드리지 않는다.
  public Map<String, Object> bind(String tool, Map<String, Object> arguments) {
    Map<String, Object> bound = new LinkedHashMap<>(arguments);
    if (tool.startsWith("search")) {
      bound.put("query", query);
      if (!"searchViewerHistory".equals(tool)) bound.put("keywords", keywords);
      if ("searchOwnerRecords".equals(tool)) bound.put("scope", scope);
    }
    return bound;
  }

  // 문맥은 지시 대상 해석이 필요할 때만 별도 호출에 전달하고, 검색어 생성기에는 질문 한 필드만 보낸다.
  public static SearchPlan prepare(Ai ai, AiSchemas schemas, String question, Map<String, Object> context,
      BooleanSupplier cancelled) {
    long started = System.nanoTime();
    List<Ai.Result> usage = new ArrayList<>();
    SearchPlan plan;
    boolean resolving = false, restored = false, fallback = false;
    String resolved = question;
    try {
      Map<String, Object> generated = generate(ai, schemas, question, cancelled, usage);
      resolving = Boolean.TRUE.equals(generated.get("needsContext"));
      validate(generated);
      if (resolving) {
        Map<String, Object> sources = referenceSources(context);
        if (sources.isEmpty()) throw new IllegalArgumentException("문맥 없음");
        Map<String, Object> resolution = call(ai, KnowledgePrompts.RESOLVE_SEARCH_REFERENCE,
            Map.of("question", question, "references", sources), schemas.searchReference(), cancelled, usage);
        resolved = resolve(question, resolution, sources);
        restored = true;
        generated = generate(ai, schemas, resolved, cancelled, usage);
        validate(generated);
        if (Boolean.TRUE.equals(generated.get("needsContext"))) {
          restored = false;
          throw new IllegalArgumentException("대상 불명확");
        }
      }
      plan = new SearchPlan((String) generated.get("query"), List.of(), "RECENT", false);
    } catch (RuntimeException failure) {
      checkCancelled(cancelled);
      if (failure instanceof CancellationException) throw failure;
      fallback = true;
      log.warn("search_plan_fallback req={} resolving={} restored={} reason={}",
          com.example.everme.common.Log.requestNumber(), resolving, restored, failure.getClass().getSimpleName());
      // 지시 대상 확인에 실패한 질문은 추측해서 검색하지 않는다.
      boolean unresolved = !restored && (resolving || question.matches("(?s).*(그 운동|그때|그것|그거|그분|거기|그 사람|that exercise|that time).*"));
      plan = new SearchPlan(restored ? resolved : question, List.of(), "RECENT", unresolved);
    }
    for (Ai.Result result : usage) {
      plan.inputTokens += result.inputTokens();
      plan.outputTokens += result.outputTokens();
      plan.cachedTokens += result.cachedTokens();
      plan.retries += result.retries();
    }
    plan.elapsedMs = (System.nanoTime() - started) / 1_000_000;
    log.info("search_plan req={} questionHash={} queryHash={} restored={} clarification={} scope={} fallback={} elapsedMs={}",
        com.example.everme.common.Log.requestNumber(), com.example.everme.common.Log.fingerprint(question),
        com.example.everme.common.Log.fingerprint(plan.query), restored, plan.clarification, plan.scope, fallback, plan.elapsedMs);
    return plan;
  }

  private static Map<String, Object> generate(Ai ai, AiSchemas schemas, String question,
      BooleanSupplier cancelled, List<Ai.Result> usage) {
    return call(ai, KnowledgePrompts.SEARCH_QUERY, Map.of("question", question), schemas.searchQuery(), cancelled, usage);
  }

  private static Map<String, Object> call(Ai ai, String prompt, Map<String, Object> input, Map<String, Object> schema,
      BooleanSupplier cancelled, List<Ai.Result> usage) {
    checkCancelled(cancelled);
    Ai.Result result = ai.structured("generation", prompt, input, schema);
    if (result != null) usage.add(result);
    checkCancelled(cancelled);
    if (result == null || result.data() == null) throw new IllegalArgumentException("검색 조건 없음");
    return result.data();
  }

  private static void validate(Map<String, Object> value) {
    Object query = value.get("query");
    if (!(query instanceof String text) || text.isBlank() || text.length() > 1000
        || !(value.get("needsContext") instanceof Boolean))
      throw new IllegalArgumentException("검색 조건 형식 오류");
  }

  // 정정·재생성 문맥에는 ID가 없는 항목도 있어 요청 내부 참조 ID를 부여한다. 모델에는 회원·프로필을 보내지 않는다.
  private static Map<String, Object> referenceSources(Map<String, Object> context) {
    Map<String, Object> sources = new LinkedHashMap<>();
    for (String field : List.of("recent", "summaries")) {
      int index = 0;
      for (Object item : JsonUtils.list(context.get(field))) {
        String text = JsonUtils.text(JsonUtils.path(item, "recent".equals(field) ? "content" : "summary"));
        String id = JsonUtils.text(JsonUtils.path(item, "id"));
        if (!text.isBlank()) sources.put(id.isBlank() ? field + ":" + index : id, text);
        index++;
      }
    }
    return sources;
  }

  private static String resolve(String question, Map<String, Object> resolution, Map<String, Object> sources) {
    if (!Boolean.TRUE.equals(resolution.get("resolved"))
        || !(resolution.get("replacements") instanceof List<?> edits) || edits.isEmpty() || edits.size() > 3)
      throw new IllegalArgumentException("대상 불명확");
    StringBuilder restored = new StringBuilder();
    int previousEnd = 0;
    for (Object edit : edits) {
      String expression = JsonUtils.text(JsonUtils.path(edit, "expression"));
      String replacement = JsonUtils.text(JsonUtils.path(edit, "replacement"));
      List<Object> ids = JsonUtils.list(JsonUtils.path(edit, "referenceIds"));
      int start = question.indexOf(expression);
      if (!expression.matches("(?is)(그|이|저|해당|위의|앞서|방금|아까|거기|여기|그때|이때|that|this|those|it|there).*" )
          || expression.length() > 100 || replacement.isBlank() || replacement.length() > 100
          || start < previousEnd || start < 0 || question.indexOf(expression, start + 1) >= 0 || ids.isEmpty())
        throw new IllegalArgumentException("지시 대상 치환 오류");
      boolean found = false;
      for (Object id : ids) {
        Object source = sources.get(JsonUtils.text(id));
        if (!(source instanceof String text)) throw new IllegalArgumentException("참조 문맥 없음");
        if (text.contains(replacement)) found = true;
      }
      if (!found) throw new IllegalArgumentException("문맥에 없는 대상");
      restored.append(question, previousEnd, start).append(replacement);
      previousEnd = start + expression.length();
    }
    restored.append(question.substring(previousEnd));
    return restored.toString();
  }

  private static void checkCancelled(BooleanSupplier cancelled) {
    if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
  }
}
