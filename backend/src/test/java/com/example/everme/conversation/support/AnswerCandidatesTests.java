package com.example.everme.conversation.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 예측 질문의 판단 후보가 합 100의 추정 비율로 정리되고, 제공하지 않은 근거는 지워지는지 확인한다.
class AnswerCandidatesTests {
  private AnswerEvidence evidence;

  @BeforeEach
  void setup() {
    evidence = new AnswerEvidence();
    evidence.add("MEMORY", "memory:1", Map.of("content", "동물을 좋아해"));
    evidence.add("MEMORY", "memory:2", Map.of("content", "비둘기가 혐오스러워"));
  }

  private static Map<String, Object> candidate(String answer, int probability, List<String> ids) {
    return Map.of("answer", answer, "probability", probability, "reasoning", "이유", "evidenceIds", ids);
  }

  @Test
  void normalizesProbabilitiesToHundredAndSortsHighestFirst() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("판단하기 어려워", 30, List.of("memory:2")),
        candidate("키울 것 같아", 40, List.of("memory:1")),
        candidate("안 키울 것 같아", 20, List.of("memory:2"))), evidence);
    assertEquals(3, result.size());
    int sum = 0;
    for (Object item : result) sum += (int) ((Map<?, ?>) item).get("probability");
    assertEquals(100, sum);
    assertEquals("키울 것 같아", ((Map<?, ?>) result.get(0)).get("answer"));
    // 40/90→44, 30/90→33, 20/90→22로 합 99라 남는 1을 가장 높은 후보에 더한다.
    assertEquals(45, ((Map<?, ?>) result.get(0)).get("probability"));
  }

  @Test
  void dropsUnknownEvidenceAndSingleCandidate() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("키울 것 같아", 70, List.of("memory:1", "memory:99")),
        candidate("안 키울 것 같아", 30, List.of("viewer:5"))), evidence);
    assertEquals(List.of("memory:1"), ((Map<?, ?>) result.get(0)).get("evidenceIds"));
    assertEquals(List.of(), ((Map<?, ?>) result.get(1)).get("evidenceIds"));
    // 비교할 후보가 하나뿐이면 보여주지 않는다.
    assertTrue(AnswerClaims.candidates(List.of(candidate("키울 것 같아", 80, List.of("memory:1"))), evidence).isEmpty());
    assertTrue(AnswerClaims.candidates(List.of(), evidence).isEmpty());
  }

  @Test
  void splitsEvenlyWhenAllProbabilitiesAreZero() {
    List<Object> result = AnswerClaims.candidates(List.of(
        candidate("가", 0, List.of()), candidate("나", 0, List.of()), candidate("다", 0, List.of())), evidence);
    int sum = 0;
    for (Object item : result) sum += (int) ((Map<?, ?>) item).get("probability");
    assertEquals(100, sum);
  }
}
