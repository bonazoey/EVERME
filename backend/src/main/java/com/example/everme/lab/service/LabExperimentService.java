package com.example.everme.lab.service;

import com.example.everme.lab.support.LabCatalog;

import com.example.everme.lab.ai.LabAi;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.dao.LabSessionDao;
import com.example.everme.lab.dao.LabMemoryDao;
import com.example.everme.lab.dao.LabRunDao;
import com.example.everme.lab.dto.LabQueryResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 실험 설정 조회·결과 내보내기·합성 인물 평가를 제공한다.
@Service
@Profile("clone-lab")
public class LabExperimentService {
  private final LabSessionDao labSessionDao;
  private final LabMemoryDao labMemoryDao;
  private final LabRunDao labRunDao;
  private final LabMemberService records;
  private final ObjectMapper json;
  private final LabCatalog catalog;
  private final LabAi ai;
  private final LabProfileService profiles;
  private final LabOwnerConversationService conversations;

  public LabExperimentService(LabSessionDao labSessionDao, LabMemoryDao labMemoryDao, LabRunDao labRunDao, LabMemberService records, ObjectMapper json, LabCatalog catalog, LabAi ai, LabProfileService profiles, LabOwnerConversationService conversations) {
    this.labSessionDao = labSessionDao;
    this.labMemoryDao = labMemoryDao;
    this.labRunDao = labRunDao;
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
  public LabQueryResponse.Export export(String user) {
    Map<String, Object> profile = profiles.snapshot(user);
    List<LabQueryResponse.Detail> all = new ArrayList<>();
    for (Map<String, Object> b : labSessionDao.selectAllOwnerSessions(user)) {
      all.add(LabQueryResponse.Detail.from(conversations.batch(user, (Long) b.get("id"))));
    }
    Object run = LabJson.parse(json, labRunDao.selectLatestRun(user));
    // Ground truth is evaluator-only and is never returned by normal profile/chat
    // APIs.
    Object truth = LabJson.path(LabJson.parse(json, records.requireMember(user).get("persona")), "scores");
    List<Object> errors = LabJson.array();
    double sum = 0;
    int count = 0;
    for (String code : catalog.codes()) {
      Object score = LabJson.path(profile, "elements", code, "score");
      if (LabJson.isNumber(score)) {
        double error = Math.abs(
            LabJson.decimal(score).doubleValue()
                - LabJson.decimal(LabJson.path(truth, code)).doubleValue());
        sum += error;
        count++;
        Map<String, Object> item = LabJson.object();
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
    return new LabQueryResponse.Export(profile, catalog.document(), all,
        labMemoryDao.selectAllMemories(user).stream().map(LabQueryResponse.Memory::from).toList(),
        run, evaluation);
  }
}
