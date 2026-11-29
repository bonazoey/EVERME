package com.example.everme.lab.support;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("clone-lab")
public class LabValidation {
  // 필드
  private final LabCatalog catalog;

  // 생성자
  public LabValidation(LabCatalog catalog) {
    this.catalog = catalog;
  }

  public static void text(String text, int max, String name) {
    if (text == null || text.isBlank() || text.length() > max) {
      throw LabException.bad(name + "을 확인해 주세요.");
    }
  }

  public static BigDecimal score(Object value) {
    if (!LabJson.isNumber(value)
        || LabJson.decimal(value).compareTo(BigDecimal.ZERO) < 0
        || LabJson.decimal(value).compareTo(new BigDecimal("100")) > 0
        || LabJson.decimal(value).stripTrailingZeros().scale() > 2) {
      throw LabException.invalid("점수는 소수 둘째 자리 이내의 0~100이어야 합니다.");
    }
    return LabJson.decimal(value);
  }

  private static void sources(Object ids, Set<String> allowed) {
    if (!LabJson.isList(ids) || LabJson.list(ids).isEmpty()) {
      throw LabException.invalid("근거 발언이 필요합니다.");
    }
    HashSet<String> used = new HashSet<String>();
    for (Object id : LabJson.list(ids)) {
      if (!LabJson.isText(id) || !allowed.contains(id.toString()) || !used.add(id.toString())) {
        throw LabException.invalid("유효하지 않거나 중복된 사용자 근거입니다.");
      }
    }
  }

  public void analysis(Map<String, Object> data, Set<String> allowed) {
    analysis(data, allowed, 40);
  }

  public void analysis(Map<String, Object> data, Set<String> allowed, int maxMemories) {
    if (!LabJson.isList(data.get("observations")) || !LabJson.isList(data.get("memories"))) {
      throw LabException.invalid("분석 응답 형식 오류입니다.");
    }
    List<Object> observations = LabJson.list(data.get("observations"));
    List<Object> memories = LabJson.list(data.get("memories"));
    if (observations.size() > 140 || memories.size() > maxMemories) {
      throw LabException.invalid("분석 결과가 너무 많습니다.");
    }
    HashSet<String> seen = new HashSet<String>();
    for (Object pointValue : observations) {
      Map<String, Object> point = LabJson.map(pointValue);
      String code = LabJson.text(point.get("code"));
      catalog.element(code);
      if (!seen.add(code)) {
        throw LabException.invalid("분석 요소가 중복되었습니다.");
      }
      score(point.get("score"));
      Object weight = point.get("strength");
      if (!LabJson.isIntegral(weight)
          || LabJson.integer(weight) < 1
          || LabJson.integer(weight) > 3) {
        throw LabException.invalid("근거 강도 오류입니다.");
      }
      sources(point.get("sourceIds"), allowed);
      String reason = LabJson.text(point.get("reason"));
      if (reason.isBlank() || reason.length() > 2000) {
        throw LabException.invalid("분석 근거 설명 오류입니다.");
      }
    }
    for (Object memoryValue : memories) {
      Map<String, Object> memory = LabJson.map(memoryValue);
      if (!Set.of(
              "FACT",
              "EXPERIENCE",
              "PREFERENCE",
              "CONDITIONAL_PREFERENCE",
              "VALUE",
              "HABIT",
              "GOAL",
              "RELATIONSHIP")
          .contains(LabJson.text(memory.get("kind")))) {
        throw LabException.invalid("기억 유형 오류입니다.");
      }
      sources(memory.get("sourceIds"), allowed);
      String content = LabJson.text(memory.get("content"));
      if (content.isBlank() || content.length() > 3000) {
        throw LabException.invalid("기억 내용 오류입니다.");
      }
    }
  }

  /** Deterministic server-side accumulation, with per-element caps. */

}
