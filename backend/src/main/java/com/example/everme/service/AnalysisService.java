package com.example.everme.service;

import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.exception.ApiException;
import com.example.everme.dao.MessageDao;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 수동 분석과 자동 구간 분석·원자적 반영을 담당한다.
@Service
public class AnalysisService {
  private final MemberDao memberDao;
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final Validation validation;
  private final ProfileService profiles;
  private final MemoryService memory;

  public AnalysisService(MemberDao memberDao, SessionDao sessionDao, MessageDao messageDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, Validation validation, ProfileService profiles, MemoryService memory) {
    this.memberDao = memberDao;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.catalog = catalog;
    this.schemas = schemas;
    this.ai = ai;
    this.validation = validation;
    this.profiles = profiles;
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
    records.requireMember(user);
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
        input.put("catalog", catalog.buildAnalysisDocument());
        input.put("maxMemories", 40);
        input.put("maxReasonLength", 1000);
        result = ai.structured("analysis", Prompts.ANALYSIS, input, schemas.analysis(catalog)).data();
        validation.analysis(result, sourceIds(sources));
      }
      Map<String, Object> analysis = result;
      Map<String, Object> merged = profiles.merge(old, JsonUtils.list(analysis.get("observations")));
      tx.executeWithoutResult(status -> {
        Map<String, Object> member = records.lockMember(user);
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

  Set<String> sourceIds(List<Object> sources) {
    HashSet<String> set = new HashSet<String>();
    for (Object s : sources) {
      set.add(JsonUtils.text(JsonUtils.path(s, "id")));
    }
    return set;
  }

  // 영구 원문 ID를 반영 근거로 기록하고 처리 완료 상태를 갱신한다.
  private void complete(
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

}
