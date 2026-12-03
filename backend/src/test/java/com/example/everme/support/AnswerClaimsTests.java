package com.example.everme.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;

class AnswerClaimsTests {
  private static AnswerEvidence evidence() {
    AnswerEvidence evidence = new AnswerEvidence();
    evidence.add("SESSION_RAG", "10", JsonUtils.object());
    evidence.add("SESSION_RAG", "11", JsonUtils.object());
    evidence.add("PROFILE", "values.family", JsonUtils.object());
    return evidence;
  }

  private static Map<String, Object> claim(String text, String type, String... ids) {
    Map<String, Object> claim = JsonUtils.object();
    claim.put("text", text);
    claim.put("type", type);
    claim.put("evidenceIds", new ArrayList<Object>(List.of((Object[]) ids)));
    return claim;
  }

  private static Map<String, Object> output(String stage, String level, List<Object> conflicts, Object... claims) {
    Map<String, Object> uncertainty = JsonUtils.object();
    uncertainty.put("level", level);
    uncertainty.put("reasons", new ArrayList<Object>());
    uncertainty.put("conflicts", conflicts);
    uncertainty.put("note", "");
    Map<String, Object> output = JsonUtils.object();
    output.put("stage", stage);
    output.put("reason", "근거");
    output.put("claims", new ArrayList<Object>(List.of(claims)));
    output.put("uncertainty", uncertainty);
    return output;
  }

  private static List<Object> reasons(Map<String, Object> answer) {
    return JsonUtils.list(JsonUtils.path(answer, "uncertainty", "reasons"));
  }

  @Test
  void derivesAnswerEvidenceAndPartialInferenceFromClaims() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("SESSION_RAG", "CERTAIN", new ArrayList<Object>(),
            claim("된장찌개를 좋아하세요.", "FACT", "10"),
            claim("가족을 소중히 여기실 거예요.", "INFERENCE", "values.family", "10")),
        evidence());
    assertEquals("된장찌개를 좋아하세요. 가족을 소중히 여기실 거예요.", answer.get("answer"));
    assertEquals(List.of("10", "values.family"), answer.get("evidenceIds"));
    assertTrue(JsonUtils.bool(answer.get("inferred")));
    assertEquals(List.of("PARTIAL_INFERENCE"), reasons(answer));
    assertEquals("MODERATE", JsonUtils.path(answer, "uncertainty", "level"));
  }

  @Test
  void relabelsFactWithoutOwnerRecordAsInference() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("PROFILE", "CERTAIN", new ArrayList<Object>(), claim("가족 중심적이에요.", "FACT", "values.family")),
        evidence());
    Map<String, Object> first = JsonUtils.map(JsonUtils.list(answer.get("claims")).get(0));
    assertEquals("INFERENCE", first.get("type"));
    assertTrue(JsonUtils.bool(first.get("relabeled")));
    assertEquals(List.of("INFERENCE_ONLY"), reasons(answer));
  }

  @Test
  void keepsOnlyConflictsBetweenTwoProvidedRecords() {
    Map<String, Object> valid = JsonUtils.object();
    valid.put("evidenceIds", new ArrayList<Object>(List.of("10", "11")));
    valid.put("note", "매운 음식 선호가 서로 다릅니다.");
    Map<String, Object> single = JsonUtils.object();
    single.put("evidenceIds", new ArrayList<Object>(List.of("10", "unknown")));
    single.put("note", "비교 대상이 하나뿐");
    Map<String, Object> answer = AnswerClaims.normalize(
        output("SESSION_RAG", "CERTAIN", new ArrayList<Object>(List.of(valid, single)),
            claim("기록이 서로 달라요.", "FACT", "10", "11")),
        evidence());
    assertEquals(1, JsonUtils.list(JsonUtils.path(answer, "uncertainty", "conflicts")).size());
    assertEquals(List.of("CONFLICTING_RECORDS"), reasons(answer));
    assertEquals("MODERATE", JsonUtils.path(answer, "uncertainty", "level"));
  }

  @Test
  void insufficientAnswerIsAlwaysUncertain() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("INSUFFICIENT", "CERTAIN", new ArrayList<Object>(), claim("기록에 없어요.", "NOTE")),
        evidence());
    assertFalse(JsonUtils.bool(answer.get("inferred")));
    assertEquals("UNCERTAIN", JsonUtils.path(answer, "uncertainty", "level"));
    assertEquals(List.of("INSUFFICIENT_EVIDENCE"), reasons(answer));
  }

  @Test
  void speechMarksInferenceAndAppendsUncertainty() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("SESSION_RAG", "CERTAIN", new ArrayList<Object>(),
            claim("동네 문화센터(\"수채화\" 반)에서 배워요.", "FACT", "10"),
            claim("그림을 오래 이어가실 거예요.", "INFERENCE", "values.family", "10")),
        evidence());
    // 추론이 섞여 '일부 불확실'이 되고, 설명이 없으면 기본 안내를 읽는다. 따옴표는 지우고 괄호는 공백으로 읽는다.
    assertEquals("동네 문화센터 수채화 반 에서 배워요. 제 추측으로는 그림을 오래 이어가실 거예요. 일부는 확실하지 않아요.",
        AnswerClaims.speech(answer));
  }

  @Test
  void speechReadsCertainFactsAsIs() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("SESSION_RAG", "CERTAIN", new ArrayList<Object>(), claim("된장찌개를 좋아하세요.", "FACT", "10")),
        evidence());
    assertEquals("된장찌개를 좋아하세요.", AnswerClaims.speech(answer));
  }

  @Test
  void speechDoesNotRepeatInferencePrefix() {
    Map<String, Object> answer = AnswerClaims.normalize(
        output("PROFILE", "MODERATE", new ArrayList<Object>(), claim("제 추측으로는 가족 중심적이에요.", "INFERENCE", "values.family")),
        evidence());
    assertTrue(AnswerClaims.speech(answer).startsWith("제 추측으로는 가족 중심적이에요."));
  }

  @Test
  void rejectsClaimCitingUnprovidedEvidence() {
    assertThrows(ApiException.class, () -> AnswerClaims.normalize(
        output("SESSION_RAG", "CERTAIN", new ArrayList<Object>(), claim("확인되지 않은 사실", "FACT", "99")),
        evidence()));
  }
}
