package com.example.everme.lab.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import com.example.everme.lab.dao.LabDao;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.common.LabSqlIdentifiers;
import com.fasterxml.jackson.databind.ObjectMapper;

// 분야별 DB 행과 모델에서 사용하는 요소별 프로필 구조를 연결한다.
@Service
@Profile("clone-lab")
public class LabProfileService {
  private final LabDao labDao;
  private final ObjectMapper json;
  private final LabCatalog catalog;

  public LabProfileService(LabDao labDao, ObjectMapper json, LabCatalog catalog) {
    this.labDao = labDao;
    this.json = json;
    this.catalog = catalog;
  }

  // 사용자 생성 시 허용된 분야 테이블에 초기 행을 만든다.
  public void initialize(String domain, Long user) {
    insertProfile(domain, user);
  }

  // 영역별 저장 행을 요소 코드별 점수·가중치·근거로 조립한다.
  public Map<String, Object> profile(Long user) {
    Map<String, Object> profile = new LinkedHashMap<>();
    for (Entry<String, List<String>> domain : catalog.domains().entrySet()) {
      Map<String, Object> row = LabJson.parseMap(json,
          selectProfile(domain.getKey(), user));
      for (String code : domain.getValue()) {
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("score", row.get(catalog.column(code)));
        Object meta = LabJson.path(row, "metadata", code);
        point.put("weight", (int) LabJson.longValue(LabJson.path(meta, "weight"), 0));
        Object sources = LabJson.path(meta, "sourceIds");
        point.put("sourceIds", LabJson.isList(sources) ? sources : LabJson.array());
        point.put("reason", LabJson.text(LabJson.path(meta, "reason"), ""));
        profile.put(code, point);
      }
    }
    return profile;
  }

  // 요소별 점수와 근거를 영역별 DB 행에 반영한다.
  public void updateProfile(Long user, Map<String, Object> profile) {
    for (Entry<String, List<String>> domain : catalog.domains().entrySet()) {
      Map<String, Object> scores = new LinkedHashMap<>();
      Map<String, Object> metadata = new LinkedHashMap<>();
      for (String code : domain.getValue()) {
        Object point = profile.get(code);
        Object score = LabJson.path(point, "score");
        scores.put(catalog.column(code), LabJson.isNumber(score) ? LabJson.decimal(score) : null);
        metadata.put(code, point);
      }
      LabSqlIdentifiers.profileColumns(scores.keySet());
      updateProfile(domain.getKey(), user, scores, LabJson.write(json, metadata));
    }
  }

  private void insertProfile(String domain, Long userId) {
    switch (domain) {
      case "emotion" -> labDao.insertProfileEmotionRow(userId);
      case "values" -> labDao.insertProfileValuesRow(userId);
      case "interests" -> labDao.insertProfileInterestsRow(userId);
      case "decision" -> labDao.insertProfileDecisionRow(userId);
      case "habits" -> labDao.insertProfileHabitsRow(userId);
      case "relations" -> labDao.insertProfileRelationsRow(userId);
      case "expression" -> labDao.insertProfileExpressionRow(userId);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    }
  }

  private String selectProfile(String domain, Long userId) {
    return switch (domain) {
      case "emotion" -> labDao.selectProfileEmotionRow(userId);
      case "values" -> labDao.selectProfileValuesRow(userId);
      case "interests" -> labDao.selectProfileInterestsRow(userId);
      case "decision" -> labDao.selectProfileDecisionRow(userId);
      case "habits" -> labDao.selectProfileHabitsRow(userId);
      case "relations" -> labDao.selectProfileRelationsRow(userId);
      case "expression" -> labDao.selectProfileExpressionRow(userId);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    };
  }

  private void updateProfile(String domain, Long userId, Map<String, Object> scores, String metadata) {
    switch (domain) {
      case "emotion" -> labDao.updateProfileEmotionRow(userId, scores, metadata);
      case "values" -> labDao.updateProfileValuesRow(userId, scores, metadata);
      case "interests" -> labDao.updateProfileInterestsRow(userId, scores, metadata);
      case "decision" -> labDao.updateProfileDecisionRow(userId, scores, metadata);
      case "habits" -> labDao.updateProfileHabitsRow(userId, scores, metadata);
      case "relations" -> labDao.updateProfileRelationsRow(userId, scores, metadata);
      case "expression" -> labDao.updateProfileExpressionRow(userId, scores, metadata);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    }
  }
}
