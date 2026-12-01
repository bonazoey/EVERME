package com.example.everme.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.everme.common.ApiException;
import com.example.everme.lab.prompt.LabPrompts;
import com.example.everme.lab.support.LabCatalog;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;

class SupportMigrationTests {
  // 이관 전후의 140개 정의·분석 입력·갱신 상한을 비교한다.
  @Test
  void catalogMatchesLab() throws Exception {
    Catalog catalog = Catalog.load(new ObjectMapper());
    LabCatalog original = LabCatalog.load(new ObjectMapper());
    assertEquals(140, catalog.codes().size());
    assertEquals(original.document(), catalog.document());
    assertEquals(original.analysisDocument(), catalog.analysisDocument());
    for (String code : catalog.codes()) {
      assertEquals(original.maxWeight(code), catalog.maxWeight(code));
    }
  }

  // 패키지 이관으로 고정 프롬프트 본문이 변경되지 않았는지 확인한다.
  // CLONE_ANSWER는 접근 등급·문장 단위 사실/추론·불확실성 규칙을 추가해 일반 백엔드에서 의도적으로 Lab과 달라졌다(2026-12-01).
  @Test
  void promptConstantsMatchLab() throws Exception {
    for (var field : Prompts.class.getFields()) {
      if (field.getType() == String.class && !"CLONE_ANSWER".equals(field.getName())) {
        assertEquals(LabPrompts.class.getField(field.getName()).get(null), field.get(null));
      }
    }
  }

  // 원문 ID 밖의 근거나 중복 요소는 일반 검증에서도 거부한다.
  @Test
  void analysisRejectsInvalidAndDuplicateEvidence() throws Exception {
    Catalog catalog = Catalog.load(new ObjectMapper());
    Validation validation = new Validation(catalog);
    Map<String, Object> point = Map.of("code", catalog.codes().iterator().next(),
        "score", 50, "strength", 2, "sourceIds", List.of("1"), "reason", "원문 근거");
    Map<String, Object> analysis = Map.of("observations", List.of(point), "memories", List.of());
    validation.analysis(analysis, Set.of("1"));
    assertThrows(ApiException.class, () -> validation.analysis(analysis, Set.of("2")));
    assertThrows(ApiException.class, () -> validation.analysis(
        Map.of("observations", List.of(point, point), "memories", List.of()), Set.of("1")));
  }
}
