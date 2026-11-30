package com.example.everme.service;

import com.example.everme.support.Catalog;

import com.example.everme.ai.Ai;
import com.example.everme.common.JsonUtils;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dto.QueryResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 실험 설정 조회·결과 내보내기·합성 인물 평가를 제공한다.
@Service
@Profile("!clone-lab & migration-test")
// 테스트 코드: 설정 비교·내보내기·합성 인물 평가를 제공한다. 일반 업무에서는 사용하지 않는다.
public class ExperimentService {
  private final SessionDao sessionDao;
  private final MemoryDao memoryDao;
  private final RunDao runDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final Catalog catalog;
  private final Ai ai;
  private final ProfileService profiles;
  private final OwnerConversationService conversations;

  public ExperimentService(SessionDao sessionDao, MemoryDao memoryDao, RunDao runDao, MemberDataService records, ObjectMapper json, Catalog catalog, Ai ai, ProfileService profiles, OwnerConversationService conversations) {
    this.sessionDao = sessionDao;
    this.memoryDao = memoryDao;
    this.runDao = runDao;
    this.records = records;
    this.json = json;
    this.catalog = catalog;
    this.ai = ai;
    this.profiles = profiles;
    this.conversations = conversations;
  }

  // 화면과 내보내기에서 사용할 전체 요소 명세를 조회한다.
  public Map<String, Object> catalog() {
    return catalog.document();
  }

  // 실험 단계별 모델 설정을 조회한다.
  public Map<String, Object> config() {
    return ai.models();
  }

  // 대화·프로필·기억·실행 상태와 관찰된 합성 인물의 오차를 내보낸다.
  public QueryResponse.Export export(String user) {
    Map<String, Object> profile = profiles.snapshot(user);
    List<QueryResponse.Detail> all = new ArrayList<>();
    for (Map<String, Object> b : sessionDao.selectAllOwnerSessions(user)) {
      all.add(QueryResponse.Detail.from(conversations.batch(user, (Long) b.get("id"))));
    }
    Object run = JsonUtils.parse(json, runDao.selectLatestRun(user));
    // Ground truth is evaluator-only and is never returned by normal profile/chat
    // APIs.
    Object truth = JsonUtils.path(JsonUtils.parse(json, records.requireMember(user).get("persona")), "scores");
    List<Object> errors = JsonUtils.array();
    double sum = 0;
    int count = 0;
    for (String code : catalog.codes()) {
      Object score = JsonUtils.path(profile, "elements", code, "score");
      if (JsonUtils.isNumber(score)) {
        double error = Math.abs(
            JsonUtils.decimal(score).doubleValue()
                - JsonUtils.decimal(JsonUtils.path(truth, code)).doubleValue());
        sum += error;
        count++;
        Map<String, Object> item = JsonUtils.object();
        item.put("code", code);
        item.put("absoluteError", error);
        errors.add(item);
      }
    }
    Map<String, Object> evaluation = new LinkedHashMap<>();
    evaluation.put("observedElements", count);
    evaluation.put("totalElements", 140);
    if (count > 0) {
      evaluation.put("meanAbsoluteError", sum / count);
    } else {
      evaluation.put("meanAbsoluteError", null);
    }
    evaluation.put("errors", errors);
    evaluation.put("note", "합성 인물의 관찰된 요소만 비교한 실험 지표입니다. 실제 사람 재현 정확도를 의미하지 않습니다.");
    return new QueryResponse.Export(profile, catalog.document(), all,
        memoryDao.selectAllMemories(user).stream().map(QueryResponse.Memory::from).toList(),
        run, evaluation);
  }
}
