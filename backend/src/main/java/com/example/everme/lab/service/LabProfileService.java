package com.example.everme.lab.service;

import com.example.everme.lab.support.LabCatalog;
import com.example.everme.lab.support.LabValidation;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.common.LabSqlIdentifiers;
import com.example.everme.dao.MemberDao;
import com.example.everme.lab.dao.LabProfileDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 분야별 DB 행과 모델에서 사용하는 요소별 프로필 구조를 연결한다.
// 분야별 프로필 조회·점수 누적 계산·갱신을 담당한다.
@Service
@Profile("clone-lab")
public class LabProfileService {
  private final MemberDao memberDao;
  private final LabProfileDao labProfileDao;
  private final ObjectMapper json;
  private final LabCatalog catalog;
  private final TransactionTemplate tx;

  public LabProfileService(MemberDao memberDao, LabProfileDao labProfileDao, ObjectMapper json, LabCatalog catalog, TransactionTemplate tx) {
    this.memberDao = memberDao;
    this.labProfileDao = labProfileDao;
    this.json = json;
    this.catalog = catalog;
    this.tx = tx;
  }

  // 사용자 생성 시 허용된 분야 테이블에 초기 행을 만든다.
  public void initialize(String domain, String user) {
    insertProfile(domain, user);
  }

  // 영역별 저장 행을 요소 코드별 점수·가중치·근거로 조립한다.
  public Map<String, Object> profile(String user) {
    Map<String, Object> profile = new LinkedHashMap<>();
    for (Entry<String, List<String>> domain : catalog.domains().entrySet()) {
      String stored = selectProfile(domain.getKey(), user);
      if (stored == null) {
        // 일반 회원가입으로 만든 회원도 처음 분석을 사용할 때 분야별 행을 준비한다.
        insertProfile(domain.getKey(), user);
        stored = selectProfile(domain.getKey(), user);
      }
      Map<String, Object> row = LabJson.parseMap(json, stored);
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
  public void updateProfile(String user, Map<String, Object> profile) {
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

  private void insertProfile(String domain, String memberEmail) {
    switch (domain) {
      case "emotion" -> labProfileDao.insertProfileEmotionRow(memberEmail);
      case "values" -> labProfileDao.insertProfileValuesRow(memberEmail);
      case "interests" -> labProfileDao.insertProfileInterestsRow(memberEmail);
      case "decision" -> labProfileDao.insertProfileDecisionRow(memberEmail);
      case "habits" -> labProfileDao.insertProfileHabitsRow(memberEmail);
      case "relations" -> labProfileDao.insertProfileRelationsRow(memberEmail);
      case "expression" -> labProfileDao.insertProfileExpressionRow(memberEmail);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    }
  }

  private String selectProfile(String domain, String memberEmail) {
    return switch (domain) {
      case "emotion" -> labProfileDao.selectProfileEmotionRow(memberEmail);
      case "values" -> labProfileDao.selectProfileValuesRow(memberEmail);
      case "interests" -> labProfileDao.selectProfileInterestsRow(memberEmail);
      case "decision" -> labProfileDao.selectProfileDecisionRow(memberEmail);
      case "habits" -> labProfileDao.selectProfileHabitsRow(memberEmail);
      case "relations" -> labProfileDao.selectProfileRelationsRow(memberEmail);
      case "expression" -> labProfileDao.selectProfileExpressionRow(memberEmail);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    };
  }

  private void updateProfile(String domain, String memberEmail, Map<String, Object> scores, String metadata) {
    switch (domain) {
      case "emotion" -> labProfileDao.updateProfileEmotionRow(memberEmail, scores, metadata);
      case "values" -> labProfileDao.updateProfileValuesRow(memberEmail, scores, metadata);
      case "interests" -> labProfileDao.updateProfileInterestsRow(memberEmail, scores, metadata);
      case "decision" -> labProfileDao.updateProfileDecisionRow(memberEmail, scores, metadata);
      case "habits" -> labProfileDao.updateProfileHabitsRow(memberEmail, scores, metadata);
      case "relations" -> labProfileDao.updateProfileRelationsRow(memberEmail, scores, metadata);
      case "expression" -> labProfileDao.updateProfileExpressionRow(memberEmail, scores, metadata);
      default -> throw new IllegalArgumentException("Unknown profile domain");
    }
  }

  // 사용자 버전과 분야별 프로필을 같은 잠금 범위에서 조회한다.
  public Map<String, Object> snapshot(String user) {
    return tx.execute(
        s -> {
          Map<String, Object> row = memberDao.selectMemberForUpdate(user);
          if (row == null) {
            throw new LabException(404, "테스트 사용자를 찾을 수 없습니다.");
          }
          Map<String, Object> r = new LinkedHashMap<>();
          r.put("memberEmail", user.toString());
          r.put("name", row.get("name").toString());
          r.put("version", ((Number) row.get("profile_version")).longValue());
          r.put("elements", profile(user));
          return r;
        });
  }

  // 요소별 상한을 적용한 가중 평균으로 다음 프로필 값을 계산한다.
  public Map<String, Object> merge(Map<String, Object> old, List<Object> observations) {
    Map<String, Object> next = LabJson.copy(old);
    HashSet<String> seen = new HashSet<String>();
    for (Object observationValue : observations) {
      Map<String, Object> observation = LabJson.map(observationValue);
      String code = LabJson.text(observation.get("code"));
      int cap = catalog.maxWeight(code);
      if (!seen.add(code)) {
        throw LabException.invalid("Duplicate merge element");
      }
      Map<String, Object> previous = LabJson.map(old.get(code));
      // 기존 점수가 명시적으로 null이면 "미관찰". score 키 자체가 없으면 기존처럼 검증 오류가 난다.
      boolean unobserved = previous.containsKey("score") && previous.get("score") == null;
      int weight = unobserved ? 0 : Math.min(LabJson.integer(previous.get("weight")), cap);
      int addition = LabJson.integer(observation.get("strength"));
      if (addition < 1 || addition > 3) {
        throw LabException.invalid("Invalid evidence strength");
      }
      int total = Math.addExact(weight, addition);
      BigDecimal observed = LabValidation.score(observation.get("score"));
      BigDecimal numerator =
          unobserved
              ? observed.multiply(BigDecimal.valueOf(addition))
              : LabValidation.score(previous.get("score"))
                  .multiply(BigDecimal.valueOf(weight))
                  .add(observed.multiply(BigDecimal.valueOf(addition)));
      Map<String, Object> point = LabJson.child(next, code);
      point.put("score", numerator.divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP));
      point.put("weight", Math.min(total, cap));
      point.put("sourceIds", LabJson.copy(observation.get("sourceIds")));
      point.put("reason", LabJson.text(observation.get("reason")));
    }
    return next;
  }
}
