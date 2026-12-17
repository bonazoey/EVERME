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

// 첫 검색은 원문 또는 복원한 질문을 사용하고, 근거 부족 시 서버가 검증한 보완 검색어로 전환한다.
public final class SearchPlan {
  private static final Logger log = LoggerFactory.getLogger(SearchPlan.class);
  private String query;
  private final List<String> keywords;
  private final String scope;
  private final boolean clarification;
  // 대변인 전용: 검색어 생성이 지시 대상을 하나로 정하지 못했다고 답한 경우와 그때 만든 되묻기 문장.
  private boolean askBack;
    private boolean requiresInference;
  private String clarifyQuestion = "";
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

  // 재검색도 서버가 검증한 검색어만 사용한다.
  public void useRetryQuery(String retryQuery) {
    if (retryQuery == null || retryQuery.isBlank() || retryQuery.length() > 1000)
      throw new IllegalArgumentException("검색어 형식 오류");
    query = retryQuery;
  }
  public List<String> keywords() { return keywords; }
  public String scope() { return scope; }
  public boolean needsClarification() { return clarification; }
  public boolean askBack() { return askBack; }
    public boolean requiresInference() { return requiresInference; }
  public String clarifyQuestion() { return clarifyQuestion; }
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

  // 문맥으로 보완 필요 여부를 판단하되 완결된 질문의 검색 문자열은 서버에서 원문으로 강제한다.
  public static SearchPlan prepare(Ai ai, AiSchemas schemas, String question, Map<String, Object> context,
      BooleanSupplier cancelled) {
    return prepare(ai, schemas, question, context, cancelled, "generation", false);
  }

  // 대변인 전용: 문맥 보완과 예상 선택 추론 여부를 기존 answer 판정 호출에서 함께 받는다.
  // 첫 질문도 추론 유형을 판정하며, 문맥 검색어 생성이 필요한 경우에만 generation 단계를 사용한다.
  // 검색어 생성이 대상을 하나로 정하지 못했다고 답하면(resolved=false) 그 되묻기 문장을 담아 askBack으로 돌려준다.
  // 그 밖의 실패(형식 오류 등)는 모호함이 아니라 오류라서, 지시어가 없는 질문은 막지 않고 원문으로 검색한다.
  public static SearchPlan prepareForViewer(Ai ai, AiSchemas schemas, String question, Map<String, Object> context,
      BooleanSupplier cancelled) {
    return prepare(ai, schemas, question, context, cancelled, "answer", true);
  }

  private static SearchPlan prepare(Ai ai, AiSchemas schemas, String question, Map<String, Object> context,
      BooleanSupplier cancelled, String stage, boolean viewer) {
    long started = System.nanoTime();
    List<Ai.Result> usage = new ArrayList<>();
    SearchPlan plan;
    boolean requiresInference = false;
    boolean resolving = false, restored = false, fallback = false, askBack = false;
    String resolved = question, clarifyQuestion = "";
    try {
      Map<String, Object> sources = referenceSources(context);
        Map<String, Object> input = Map.of("question", question, "references", sources);
        Map<String, Object> decision = call(ai, stage, KnowledgePrompts.SEARCH_QUESTION_DECISION,
            input, schemas.searchQuestionDecision(), cancelled, usage);
        if (!(decision.get("needsContext") instanceof Boolean))
          throw new IllegalArgumentException("검색 질문 판정 형식 오류");
        requiresInference = viewer && Boolean.TRUE.equals(decision.get("requiresInference"));
        resolving = Boolean.TRUE.equals(decision.get("needsContext"));
        if (resolving) {
          if (sources.isEmpty()) throw new IllegalArgumentException("문맥 없음");
          Map<String, Object> generated = call(ai, "generation", KnowledgePrompts.CONTEXTUAL_SEARCH_QUERY,
              input, schemas.contextualSearchQuery(), cancelled, usage);
          if (viewer && Boolean.FALSE.equals(generated.get("resolved"))) {
            askBack = true;
            clarifyQuestion = clarifyText(generated.get("clarifyQuestion"));
          } else {
            resolved = validateContextualQuery(generated, sources);
            restored = true;
          }
        }
        plan = new SearchPlan(resolved, List.of(), "RECENT", askBack);
    } catch (RuntimeException failure) {
      checkCancelled(cancelled);
      if (failure instanceof CancellationException) throw failure;
      fallback = true;
      log.warn("search_plan_fallback req={} resolving={} restored={} reason={} detail={}",
          com.example.everme.common.Log.requestNumber(), resolving, restored, failure.getClass().getSimpleName(),
          failure instanceof IllegalArgumentException ? failure.getMessage() : "");
      // 지시 대상 확인에 실패한 질문은 추측해서 검색하지 않는다.
      // 대변인은 모호하다는 답(askBack)을 위에서 따로 받으므로, 여기서는 지시어가 있는 질문만 막는다.
      boolean unresolved = !restored && ((resolving && !viewer) || unclearTarget(question));
      plan = new SearchPlan(restored ? resolved : question, List.of(), "RECENT", unresolved);
    }
    plan.askBack = askBack;
    plan.requiresInference = requiresInference;
    plan.clarifyQuestion = clarifyQuestion;
    for (Ai.Result result : usage) {
      plan.inputTokens += result.inputTokens();
      plan.outputTokens += result.outputTokens();
      plan.cachedTokens += result.cachedTokens();
      plan.retries += result.retries();
    }
    plan.elapsedMs = (System.nanoTime() - started) / 1_000_000;
    log.info("search_plan req={} questionHash={} queryHash={} restored={} clarification={} scope={} fallback={} elapsedMs={} mode={} requiresInference={}",
        com.example.everme.common.Log.requestNumber(), com.example.everme.common.Log.fingerprint(question),
        com.example.everme.common.Log.fingerprint(plan.query), restored, plan.clarification, plan.scope, fallback, plan.elapsedMs,
        askBack ? "ask_back" : plan.clarification ? "unresolved" : restored ? "contextual" : "original", requiresInference);
    return plan;
  }

  // 되묻기 문장은 한 문장 길이만 받고, 비었거나 너무 길면 비워 둔다(호출하는 쪽이 기본 문구를 쓴다).
  private static String clarifyText(Object value) {
    String text = value instanceof String raw ? raw.strip() : "";
    return text.length() > 200 ? "" : text;
  }

  // 이전 대화 없이 지시어나 생략된 후속 질문만 있으면 검색 대상을 추측하지 않는다.
  private static boolean unclearTarget(String question) {
    return question.matches("(?is).*(그 운동|그때|그것|그거|그분|거기|그 사람|that exercise|that time).*" )
        || question.strip().matches("(?is)(또|다른\\s*(건|것|거)|왜|그래서|그리고|더|그다음|그 다음|그때는|또는|more|why)[?？.!\\s]*");
  }

  private static Map<String, Object> call(Ai ai, String stage, String prompt, Map<String, Object> input, Map<String, Object> schema,
      BooleanSupplier cancelled, List<Ai.Result> usage) {
    checkCancelled(cancelled);
    Ai.Result result = ai.structured(stage, prompt, input, schema);
    if (result != null) usage.add(result);
    checkCancelled(cancelled);
    if (result == null || result.data() == null) throw new IllegalArgumentException("검색 조건 없음");
    return result.data();
  }

  private static String validateContextualQuery(Map<String, Object> value, Map<String, Object> sources) {
    Object query = value.get("query");
    if (!(query instanceof String text) || text.isBlank() || text.length() > 1000
        || !Boolean.TRUE.equals(value.get("resolved")))
      throw new IllegalArgumentException("검색 조건 형식 오류");
    List<Object> ids = JsonUtils.list(value.get("referenceIds"));
    if (ids.isEmpty() || ids.size() > 5) throw new IllegalArgumentException("참조 문맥 없음");
    for (Object id : ids) if (!(id instanceof String key) || !sources.containsKey(key))
      throw new IllegalArgumentException("참조 문맥 없음");
    return (String) query;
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

  private static void checkCancelled(BooleanSupplier cancelled) {
    if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
  }
}
