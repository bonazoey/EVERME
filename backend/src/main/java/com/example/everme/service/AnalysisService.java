package com.example.everme.service;

import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.RunPolicy;
import com.example.everme.common.Timing;
import com.example.everme.common.AiUsage;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.RunDao;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 수동 분석과 자동 구간 분석·원자적 반영을 담당한다.
@Service
@Profile("!clone-lab")
public class AnalysisService {
  private final MemberDao memberDao;
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final RunDao runDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final Validation validation;
  private final ProfileService profiles;
  private final OwnerConversationService conversations;
  private final MemoryService memory;

  public AnalysisService(MemberDao memberDao, SessionDao sessionDao, MessageDao messageDao, RunDao runDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, Validation validation, ProfileService profiles, OwnerConversationService conversations, MemoryService memory) {
    this.memberDao = memberDao;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.runDao = runDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.catalog = catalog;
    this.schemas = schemas;
    this.ai = ai;
    this.validation = validation;
    this.profiles = profiles;
    this.conversations = conversations;
    this.memory = memory;
  }

  static String normalized(String text) {
    return text.strip().replaceAll("\\s+", " ");
  }

  // 완료된 20쌍 구간만 분석·반영한다. 체크포인트로 재요청 시 중복 반영을 막는다.
  public void analyzeCompletedContexts(String user, Long batch) {
    processContexts(user, batch, false);
  }

  // 수동 갱신은 20쌍 미만인 마지막 구간까지 반영하고 처리한 쌍 수를 반환한다.
  public int analyzePendingContexts(String user, Long batch) {
    return processContexts(user, batch, true);
  }

  private int processContexts(String user, Long batch, boolean includePartial) {
    manualAllowed(records.requireMember(user), false);
    int processed = 0;
    while (true) {
      Map<String, Object> row = records.requireBatch(user, batch);
      Map<String, Object> previous = JsonUtils.parseMap(json, row.get("analysis"));
      int through = JsonUtils.integer(previous.get("ownerAnalyzedThrough"));
      List<Map<String, Object>> turns = messageDao.selectAllSessionMessages(batch);
      int boundary = (through / 20 + 1) * 20;
      if (turns.size() <= through || (!includePartial && turns.size() < boundary)) return processed;
      int end = Math.min(boundary, turns.size());
      List<Map<String, Object>> selected = new ArrayList<>(turns.subList(through, end));
      Set<String> seen = duplicateTexts(user);
      Set<String> ids = new HashSet<>();
      List<Object> sources = JsonUtils.array();
      for (Map<String, Object> turn : selected) {
        String id = turn.get("id").toString();
        ids.add(id);
        String text = turn.get("user_text").toString();
        if (seen.add(normalized(text))) sources.add(Map.of("id", id, "text", text));
      }
      Map<String, Object> snapshot = profiles.snapshot(user);
      long version = JsonUtils.longValue(snapshot.get("version"));
      Map<String, Object> old = JsonUtils.map(snapshot.get("elements"));
      Map<String, Object> result = JsonUtils.object();
      result.put("observations", List.of());
      result.put("memories", List.of());
      if (!sources.isEmpty()) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("sources", sources);
        input.put("summaries", List.of());
        input.put("catalog", catalog.analysisDocument());
        input.put("maxMemories", 40);
        input.put("maxReasonLength", 1000);
        result = ai.structured("analysis", Prompts.ANALYSIS, input, schemas.analysis(catalog)).data();
        validation.analysis(result, sourceIds(sources));
      }
      Map<String, Object> analysis = result;
      Map<String, Object> merged = profiles.merge(old, JsonUtils.list(analysis.get("observations")));
      tx.executeWithoutResult(status -> {
        Map<String, Object> member = records.lockMember(user);
        manualAllowed(member, false);
        Map<String, Object> current = JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
        if (JsonUtils.integer(current.get("ownerAnalyzedThrough")) >= end) return;
        if (JsonUtils.longValue(member.get("profile_version")) != version
            || JsonUtils.integer(current.get("ownerAnalyzedThrough")) != through) {
          throw ApiException.conflict("분석 중 프로필이 변경되었습니다. 다음 요청에서 다시 처리합니다.");
        }
        profiles.updateProfile(user, merged);
        complete(current, selected, ids);
        current.put("ownerAnalyzedThrough", end);
        current.put("ownerContextAnalysis", analysis);
        if (sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, current)) != 1
            || memberDao.updateProfileVersion(user, version) != 1) {
          throw ApiException.conflict("대화 구간 분석 결과 저장 충돌입니다.");
        }
        memory.retain(user, user, "owner");
      });
      processed += end - through;
    }
  }

  Set<String> duplicateTexts(String user) {
    HashSet<String> set = new HashSet<String>();
    for (Map<String, Object> row : messageDao.selectAllSavedSources(user)) {
      set.add(normalized(row.get("user_text").toString()));
    }
    return set;
  }

  private List<Object> freshSources(String user, Long batch) {
    Set<String> seen = duplicateTexts(user);
    List<Object> source = JsonUtils.array();
    for (Map<String, Object> t : messageDao.selectAllSessionMessages(batch)) {
      String text = t.get("user_text").toString();
      if (("pending".equals(t.get("status").toString())
          || "analyzed".equals(t.get("status").toString()))
          && seen.add(normalized(text))) {
        Map<String, Object> item = JsonUtils.object();
        item.put("id", t.get("id").toString());
        item.put("text", text);
        source.add(item);
      }
    }
    return source;
  }

  Set<String> sourceIds(List<Object> sources) {
    HashSet<String> set = new HashSet<String>();
    for (Object s : sources) {
      set.add(JsonUtils.text(JsonUtils.path(s, "id")));
    }
    return set;
  }

  // 미반영 원문을 분석하고 프로필을 변경하지 않은 채 초안을 저장한다.
  public Map<String, Object> analyze(String user, Long batch, boolean automatic) {
    try (Timing timing = new Timing("analysis.batch")) {
      manualAllowed(records.requireMember(user), automatic);
      Map<String, Object> row = records.requireBatch(user, batch);
      if ("saved".equals(row.get("status"))) {
        Map<String, Object> response = conversations.batch(user, batch);
        timing.mark("already_saved");
        timing.success();
        return response;
      }
      int turnCount = ((Number) row.get("turn_count")).intValue();
      List<Object> sources = freshSources(user, batch);
      timing.mark("load_sources");
      Map<String, Object> analysis = analyzeWindows(user, batch, sources);
      timing.mark("summaries_and_analysis_llm");
      validation.analysis(
          analysis, sourceIds(sources), Math.max(40, ((sources.size() + 9) / 10) * 40));
      timing.mark("validate_analysis");
      Map<String, Object> previous = JsonUtils.parseMap(json, row.get("analysis"));
      Object processed = previous.get("processedSourceIds");
      if (JsonUtils.isList(processed)) {
        analysis.put("processedSourceIds", processed);
      }
      analysis.put("turnCount", turnCount);
      Object evidence = previous.get("processedEvidence");
      if (JsonUtils.isList(evidence))
        analysis.put("processedEvidence", evidence);
      tx.executeWithoutResult(
          s -> {
            manualAllowed(records.lockMember(user), automatic);
            if (((Number) records.requireBatch(user, batch).get("turn_count")).intValue() != turnCount) {
              throw ApiException.conflict("분석 중 대화가 추가되었습니다. 다시 분석해 주세요.");
            }
            if (sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, analysis)) != 1) {
              throw ApiException.conflict("이미 저장된 배치입니다.");
            }
            messageDao.updateMessagesAnalyzed(batch);
          });
      timing.mark("save_analysis_draft");
      Map<String, Object> response = conversations.batch(user, batch);
      timing.mark("read_response_from_db");
      timing.success();
      return response;
    }
  }

  // 10쌍 분석 창과 이전 요약을 구성하고 관찰 결과를 병합한다.
  private Map<String, Object> analyzeWindows(String user, Long batch, List<Object> sources) {
    ArrayList<Map<String, Object>> history = new ArrayList<>(messageDao.selectAllSessionMessages(batch));
    Map<String, Object> output = new LinkedHashMap<>();
    List<Object> observations = JsonUtils.childList(output, "observations");
    List<Object> memories = JsonUtils.childList(output, "memories");
    List<Object> windows = JsonUtils.childList(output, "windows");
    LinkedHashMap<String, List<Map<String, Object>>> grouped = new LinkedHashMap<String, List<Map<String, Object>>>();
    HashMap<Integer, Object> summaries = new HashMap<Integer, Object>();
    Object cached = JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis")).get("summaryCache");
    if (JsonUtils.isMap(cached)) {
      JsonUtils.map(cached).forEach((key, value) -> summaries.put(Integer.parseInt(key), value));
    }
    long inputTokens = 0, outputTokens = 0, elapsed = 0, cachedTokens = 0;
    int retries = 0;
    for (int offset = 0; offset < sources.size(); offset += 10) {
      List<Object> current = JsonUtils.array();
      for (int i = offset; i < Math.min(offset + 10, sources.size()); i++) {
        current.add(sources.get(i));
      }
      String first = JsonUtils.text(JsonUtils.path(current.get(0), "id"));
      int before = 0;
      while (before < history.size() && !history.get(before).get("id").toString().equals(first)) {
        before++;
      }
      int complete = (((Number) history.get(before).get("ordinal")).intValue() - 1) / 10;
      List<Object> context = JsonUtils.array();
      for (int block = Math.max(0, complete - 5); block < complete; block++) {
        if (!summaries.containsKey(block)) {
          Map<String, Object> request = new LinkedHashMap<>();
          List<Object> turns = JsonUtils.childList(request, "turns");
          final int blockStart = block * 10;
          for (Map<String, Object> t : history.stream()
              .filter(
                  t -> ((Number) t.get("ordinal")).intValue() > blockStart
                      && ((Number) t.get("ordinal")).intValue() <= blockStart + 10)
              .toList()) {
            turns.add(pair(t.get("user_text"), t.get("assistant_text")));
          }
          Result summary = ai.structured(
              "summary",
              Prompts.HISTORY_SUMMARY,
              request,
              schemas.object(Map.of("summary", schemas.string())));
          Validation.text(JsonUtils.text(summary.data().get("summary")), 1000, "대화 요약");
          summaries.put(block, summary.data());
          inputTokens += summary.inputTokens();
          outputTokens += summary.outputTokens();
          elapsed += summary.elapsedMs();
          cachedTokens += summary.cachedTokens();
          retries += summary.retries();
        }
        Map<String, Object> entry = JsonUtils.object();
        entry.put("from", block * 10 + 1);
        entry.put("to", block * 10 + 10);
        entry.put("summary", JsonUtils.text(JsonUtils.path(summaries.get(block), "summary")));
        context.add(entry);
      }
      Map<String, Object> request = new LinkedHashMap<>();
      request.put("maxMemories", 40);
      request.put("maxReasonLength", 1000);
      request.put("sources", current);
      request.put("summaries", context);
      request.put("catalog", catalog.analysisDocument());
      Result result = ai.structured("analysis", Prompts.ANALYSIS, request, schemas.analysis(catalog));
      validation.analysis(result.data(), sourceIds(current));
      inputTokens += result.inputTokens();
      outputTokens += result.outputTokens();
      elapsed += result.elapsedMs();
      cachedTokens += result.cachedTokens();
      retries += result.retries();
      for (Object observation : JsonUtils.list(result.data().get("observations"))) {
        grouped
            .computeIfAbsent(
                JsonUtils.text(JsonUtils.path(observation, "code")), k -> new ArrayList<>())
            .add(JsonUtils.map(observation));
      }
      for (Object memory : JsonUtils.list(result.data().get("memories"))) {
        memories.add(memory);
      }
      Map<String, Object> window = JsonUtils.object();
      window.put("sourceIds", new ArrayList<Object>(sourceIds(current)));
      window.put("summaries", context);
      window.put("observations", result.data().get("observations"));
      windows.add(window);
    }
    for (List<Map<String, Object>> group : grouped.values()) {
      Map<String, Object> combined = JsonUtils.copy(group.getFirst());
      LinkedHashSet<String> ids = new LinkedHashSet<String>();
      BigDecimal sum = BigDecimal.ZERO;
      int weight = 0;
      ArrayList<String> reasons = new ArrayList<String>();
      for (Map<String, Object> item : group) {
        int strength = JsonUtils.integer(item.get("strength"));
        weight += strength;
        sum = sum.add(JsonUtils.decimal(item.get("score")).multiply(BigDecimal.valueOf(strength)));
        for (Object id : JsonUtils.list(item.get("sourceIds"))) {
          ids.add(JsonUtils.text(id));
        }
        reasons.add(JsonUtils.text(item.get("reason")));
      }
      String explanation = String.join(" / ", new LinkedHashSet<>(reasons));
      if (explanation.length() > 2000) {
        explanation = explanation.substring(0, 1950) + "… 전체 근거 설명은 창별 분석을 참조하세요.";
      }
      combined.put("score", sum.divide(BigDecimal.valueOf(weight), 2, RoundingMode.HALF_UP));
      combined.put("strength", Math.min(3, weight));
      combined.put("sourceIds", new ArrayList<Object>(ids));
      combined.put("reason", explanation);
      observations.add(combined);
    }
    Map<String, Object> cache = JsonUtils.child(output, "summaryCache");
    summaries.forEach((key, value) -> cache.put(key.toString(), value));
    Map<String, Object> metrics = JsonUtils.child(output, "metrics");
    metrics.put("inputTokens", inputTokens);
    metrics.put("outputTokens", outputTokens);
    metrics.put("elapsedMs", elapsed);
    metrics.put("cachedTokens", cachedTokens);
    metrics.put("retries", retries);
    return output;
  }

  // 검증된 분석을 프로필·근거·원문 상태에 원자적으로 반영한다.
  public Map<String, Object> save(String user, Long batch, boolean automatic) {
    try (Timing timing = new Timing("profile.save")) {
      Map<String, Object> row = records.requireMember(user);
      manualAllowed(row, automatic);
      memory.repairEmbeddings(user);
      Map<String, Object> b = records.requireBatch(user, batch);
      if ("saved".equals(b.get("status"))) {
        Map<String, Object> response = profiles.snapshot(user);
        timing.mark("already_saved");
        timing.success();
        return response;
      }
      if (!"analyzed".equals(b.get("status"))) {
        throw ApiException.conflict("먼저 분석해 주세요.");
      }
      Map<String, Object> analysis = JsonUtils.parseMap(json, b.get("analysis"));
      List<Object> observations = JsonUtils.list(analysis.get("observations"));
      List<Object> sources = freshSources(user, batch);
      validation.analysis(
          analysis, sourceIds(sources), Math.max(40, ((sources.size() + 9) / 10) * 40));
      // Snapshot profile + version together. External calls must never run while
      // holding a DB lock.
      Map<String, Object> snapshot = profiles.snapshot(user);
      long version = JsonUtils.longValue(snapshot.get("version"));
      Map<String, Object> old = JsonUtils.map(snapshot.get("elements"));
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("previous", old);
      input.put("observations", observations);
      Map<String, Object> caps = JsonUtils.child(input, "maxWeights");
      for (Object observation : observations) {
        String code = JsonUtils.text(JsonUtils.path(observation, "code"));
        caps.put(code, catalog.maxWeight(code));
      }
      input.put("updatePolicyVersion", catalog.policyVersion());
      timing.mark("load_profile_validate_and_prepare_merge");
      Map<String, Object> merged = profiles.merge(old, observations);
      timing.mark("merge_server");
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> current = records.lockMember(user);
            manualAllowed(current, automatic);
            Map<String, Object> currentBatch = records.requireBatch(user, batch);
            if ("saved".equals(currentBatch.get("status"))) {
              return;
            }
            if (((Number) current.get("profile_version")).longValue() != version) {
              throw ApiException.conflict("프로필이 변경되었습니다. 저장을 다시 실행해 주세요.");
            }
            if (!Objects.equals(currentBatch.get("analysis"), b.get("analysis"))) {
              throw ApiException.conflict("분석 초안이 변경되었습니다. 결과를 확인한 뒤 저장해 주세요.");
            }
            validation.analysis(
                analysis,
                sourceIds(freshSources(user, batch)),
                Math.max(40, ((sources.size() + 9) / 10) * 40));
            profiles.updateProfile(user, merged);
            List<Map<String, Object>> currentTurns = messageDao.selectAllSessionMessages(batch);
            Map<String, Object> persisted = JsonUtils.copy(analysis);
            persisted.put("updatePolicyVersion", catalog.policyVersion());
            persisted.put("maxWeights", input.get("maxWeights"));
            List<Object> changes = JsonUtils.childList(persisted, "changes");
            for (Object observation : observations) {
              String code = JsonUtils.text(JsonUtils.path(observation, "code"));
              Object previousScore = JsonUtils.path(old, code, "score");
              Object storedScore = JsonUtils.path(merged, code, "score");
              Map<String, Object> change = JsonUtils.object();
              change.put("code", code);
              change.put("previous", previousScore);
              change.put("observed", JsonUtils.path(observation, "score"));
              change.put("stored", storedScore);
              if (JsonUtils.isNumber(previousScore)) {
                change.put(
                    "delta", JsonUtils.decimal(storedScore).subtract(JsonUtils.decimal(previousScore)));
              } else {
                change.put("delta", null);
              }
              changes.add(change);
            }
            complete(
                persisted,
                currentTurns,
                currentTurns.stream()
                    .filter(t -> Set.of("pending", "analyzed").contains(t.get("status").toString()))
                    .map(t -> t.get("id").toString())
                    .collect(Collectors.toSet()));
            if (sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, persisted)) != 1
                || memberDao.updateProfileVersion(user, version) != 1) {
              throw ApiException.conflict("저장 충돌입니다.");
            }
            memory.retain(user, user, "owner");
          });
      timing.mark("db_transaction");
      Map<String, Object> response = profiles.snapshot(user);
      timing.mark("read_response_from_db");
      timing.success();
      return response;
    }
  }

  private static Map<String, Object> pair(Object user, Object assistant) {
    Map<String, Object> turn = JsonUtils.object();
    turn.put("user", user);
    turn.put("assistant", assistant);
    return turn;
  }

  private void manualAllowed(Map<String, Object> row, boolean automatic) {
    RunPolicy.checkManual(JsonUtils.parseMap(json, runDao.selectLatestRun((String) row.get("email"))), automatic);
  }

  // 영구 원문 ID를 반영 근거로 기록하고 처리 완료 상태를 갱신한다.
  public void complete(
      Map<String, Object> details, List<Map<String, Object>> turns, Set<String> ids) {
    List<Object> evidence = JsonUtils.childList(details, "processedEvidence");
    List<Object> processed = JsonUtils.childList(details, "processedSourceIds");
    Set<String> known = new HashSet<>();
    processed.forEach(id -> known.add(JsonUtils.text(id)));
    for (Map<String, Object> turn : turns) {
      String id = turn.get("id").toString();
      if (ids.contains(id)) {
        if (known.add(id)) {
          processed.add(id);
          Map<String, Object> item = JsonUtils.object();
          item.put("id", id);
          item.put("user_text", turn.get("user_text").toString());
          evidence.add(item);
        }
        messageDao.updateMessageStatus(Long.valueOf(id), "saved");
      }
    }
  }

  private Map<String, Object> details(String user, Long batch) {
    return JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
  }

  private Map<String, Object> segment(Map<String, Object> details, int number) {
    List<Object> segments = JsonUtils.list(details.get("segments"));
    if (number < 1 || number > segments.size()) {
      return null;
    }
    return JsonUtils.map(segments.get(number - 1));
  }

  private List<Object> fresh(String user, Long batch, Map<String, Object> selected) {
    HashSet<String> ids = new HashSet<String>();
    for (Object id : JsonUtils.list(selected.get("sourceIds"))) {
      ids.add(JsonUtils.text(id));
    }
    Set<String> seen = duplicateTexts(user);
    List<Object> result = JsonUtils.array();
    for (Map<String, Object> turn : messageDao.selectAllSessionMessages(batch)) {
      if (ids.contains(turn.get("id").toString())
          && seen.add(normalized(turn.get("user_text").toString()))) {
        Map<String, Object> item = JsonUtils.object();
        item.put("id", turn.get("id").toString());
        item.put("text", turn.get("user_text").toString());
        result.add(item);
      }
    }
    return result;
  }

  // 고정된 자동 실행 구간을 분석하고 초안과 진행률을 저장한다.
  public void analyzeSegment(String user, Long batch, int number) {
    try (Timing timing = new Timing("pipeline.analyze")) {
      Map<String, Object> selected = JsonUtils.copy(segment(details(user, batch), number));
      if (!"generated".equals(JsonUtils.text(selected.get("status")))) {
        timing.success();
        return;
      }
      List<Object> sources = fresh(user, batch, selected);
      List<Object> summaries = JsonUtils.array();
      List<Map<String, Object>> turns = messageDao.selectAllSessionMessages(batch);
      for (int prior = Math.max(1, number - 5); prior < number; prior++) {
        Map<String, Object> old = segment(details(user, batch), prior);
        if (!JsonUtils.isText(old.get("summary"))) {
          Map<String, Object> request = new LinkedHashMap<>();
          List<Object> pairs = JsonUtils.childList(request, "turns");
          final Set<String> priorIds = new HashSet<String>();
          for (Object source : JsonUtils.list(old.get("sourceIds"))) {
            priorIds.add(JsonUtils.text(source));
          }
          for (Map<String, Object> turn :
              turns.stream().filter(t -> priorIds.contains(t.get("id").toString())).toList()) {
            Map<String, Object> pair = JsonUtils.object();
            pair.put("user", turn.get("user_text").toString());
            pair.put("assistant", turn.get("assistant_text").toString());
            pairs.add(pair);
          }
          Result result =
              ai.structured(
                  "summary",
                  Prompts.SEGMENT_SUMMARY,
                  request,
                  schemas.object(Map.of("summary", schemas.string())));
          Validation.text(JsonUtils.text(result.data().get("summary")), 1000, "대화 요약");
          final int index = prior;
          tx.executeWithoutResult(
              s -> {
                Map<String, Object> row = records.lockMember(user);
                Map<String, Object> latest = details(user, batch);
                Map<String, Object> item = segment(latest, index);
                if (!item.containsKey("summary")) {
                  item.put("summary", result.data().get("summary"));
                  item.put("summaryMetrics", AiUsage.metrics(result));
                  sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, latest));
                  Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun((String) row.get("email")));
                  AiUsage.accumulate(run, AiUsage.metrics(result));
                  runDao.insertRunState(user, JsonUtils.write(json, run));
                }
              });
          old = segment(details(user, batch), prior);
        }
        Map<String, Object> entry = JsonUtils.object();
        entry.put("from", old.get("from"));
        entry.put("to", old.get("to"));
        entry.put("summary", old.get("summary"));
        summaries.add(entry);
      }
      timing.mark("prepare_and_cache_summaries");
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("catalog", catalog.analysisDocument());
      input.put("sources", sources);
      input.put("summaries", summaries);
      input.put("maxMemories", 40);
      input.put("maxReasonLength", 1000);
      Ai.Result result =
          sources.isEmpty()
              ? null
              : ai.structured("analysis", Prompts.ANALYSIS, input, schemas.analysis(catalog));
      Map<String, Object> analysis = result == null ? new LinkedHashMap<>() : JsonUtils.copy(result.data());
      if (result == null) {
        analysis.put("observations", JsonUtils.array());
        analysis.put("memories", JsonUtils.array());
      } else {
        analysis.put("metrics", AiUsage.metrics(result));
      }
      analysis.put("summaries", summaries);
      validation.analysis(analysis, sourceIds(sources));
      timing.mark("analyze_and_validate");
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> row = records.lockMember(user);
            Map<String, Object> latest = details(user, batch);
            Map<String, Object> current = segment(latest, number);
            if (!"generated".equals(JsonUtils.text(current.get("status")))) {
              return;
            }
            if (!Objects.equals(current.get("sourceIds"), selected.get("sourceIds"))) {
              throw ApiException.conflict("분석 대상이 변경되었습니다.");
            }
            current.put("analysis", analysis);
            current.put("status", "analyzed");
            for (Object id : JsonUtils.list(current.get("sourceIds"))) {
              messageDao.updateMessageStatus(Long.valueOf(JsonUtils.text(id)), "analyzed");
            }
            sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, latest));
            Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun((String) row.get("email")));
            run.put("analyzedPairs", JsonUtils.integer(current.get("to")));
            run.put("analysisPhase", "ready_to_save");
            if (result != null) {
              AiUsage.accumulate(run, AiUsage.metrics(result));
            }
            runDao.insertRunState(user, JsonUtils.write(json, run));
          });
      timing.mark("persist_draft");
      timing.success();
    }
  }

  // 구간 순서와 중복 근거를 검증하고 프로필·완료 상태·진행률을 함께 저장한다.
  public void saveSegment(String user, Long batch, int number) {
    try (Timing timing = new Timing("pipeline.save")) {
      memory.repairEmbeddings(user);
      Map<String, Object> selected = JsonUtils.copy(segment(details(user, batch), number));
      if ("saved".equals(JsonUtils.text(selected.get("status")))) {
        timing.success();
        return;
      }
      if (!"analyzed".equals(JsonUtils.text(selected.get("status")))) {
        throw ApiException.conflict("먼저 구간을 분석해 주세요.");
      }
      Map<String, Object> analysis = JsonUtils.map(selected.get("analysis"));
      List<Object> observations = JsonUtils.list(analysis.get("observations"));
      validation.analysis(analysis, sourceIds(fresh(user, batch, selected)));
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> row = records.lockMember(user);
            Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun((String) row.get("email")));
            Map<String, Object> latest = details(user, batch);
            Map<String, Object> current = segment(latest, number);
            if ("saved".equals(JsonUtils.text(current.get("status")))) {
              return;
            }
            if (JsonUtils.integer(run.get("savedPairs")) != JsonUtils.integer(selected.get("from")) - 1
                || !Objects.equals(current.get("analysis"), analysis)) {
              throw ApiException.conflict("구간 저장 순서 또는 초안이 변경되었습니다.");
            }
            validation.analysis(analysis, sourceIds(fresh(user, batch, selected)));
            Map<String, Object> old = profiles.profile(user);
            Map<String, Object> merged = profiles.merge(old, observations);
            profiles.updateProfile(user, merged);
            List<Map<String, Object>> currentTurns = messageDao.selectAllSessionMessages(batch);
            Set<String> completedIds = new HashSet<>();
            JsonUtils.list(selected.get("sourceIds"))
                .forEach(id -> completedIds.add(JsonUtils.text(id)));
            complete(latest, currentTurns, completedIds);
            List<Object> changes = new ArrayList<Object>();
            current.put("changes", changes);
            Map<String, Object> caps = JsonUtils.object();
            current.put("maxWeights", caps);
            for (Object observation : observations) {
              String code = JsonUtils.text(JsonUtils.path(observation, "code"));
              caps.put(code, catalog.maxWeight(code));
              Object previousScore = JsonUtils.path(old, code, "score");
              Object storedScore = JsonUtils.path(merged, code, "score");
              Map<String, Object> change = JsonUtils.object();
              change.put("code", code);
              change.put("previous", previousScore);
              change.put("observed", JsonUtils.path(observation, "score"));
              change.put("stored", storedScore);
              if (JsonUtils.isNumber(previousScore)) {
                change.put(
                    "delta", JsonUtils.decimal(storedScore).subtract(JsonUtils.decimal(previousScore)));
              } else {
                change.put("delta", null);
              }
              changes.add(change);
            }
            current.put("updatePolicyVersion", catalog.policyVersion());
            current.put("status", "saved");
            long version = ((Number) row.get("profile_version")).longValue();
            current.put("profileVersion", version + 1);
            LinkedHashSet<String> ids = new LinkedHashSet<String>();
            for (Object id : JsonUtils.list(latest.get("processedSourceIds"))) {
              ids.add(JsonUtils.text(id));
            }
            for (Object id : JsonUtils.list(current.get("sourceIds"))) {
              ids.add(JsonUtils.text(id));
            }
            latest.put("processedSourceIds", new ArrayList<Object>(ids));
            latest.put("observations", analysis.get("observations"));
            latest.put("memories", analysis.get("memories"));
            latest.put("changes", changes);
            latest.put("updatePolicyVersion", catalog.policyVersion());
            latest.put("maxWeights", caps);
            if (memberDao.updateProfileVersion(user, version) != 1) {
              throw ApiException.conflict("프로필 저장 충돌");
            }
            run.put("savedPairs", JsonUtils.integer(current.get("to")));
            run.put("completedPairs", JsonUtils.integer(current.get("to")));
            run.put("completedBatches", number);
            run.put("analysisPhase", number == 100 ? "completed" : "waiting");
            run.put("heartbeatAt", System.currentTimeMillis());
            sessionDao.updateSessionAnalysis(
                    batch, JsonUtils.write(json, latest));
            runDao.insertRunState(user, JsonUtils.write(json, run));
            memory.retain(user, user, "owner");
          });
      timing.mark("merge_and_commit");
      timing.success();
    }
  }
}
