package com.example.everme.conversation.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// 분석 프로필의 표현 점수가 뚜렷하고 근거가 충분한 요소만 말투 카드 지시문이 되는지 확인한다.
class SpeakingStyleTests {

  private static Map<String, Object> point(String score, int weight) {
    Map<String, Object> point = new HashMap<>();
    point.put("score", score == null ? null : new BigDecimal(score));
    point.put("weight", weight);
    point.put("reason", "기록 내용이 섞인 분석 이유");
    point.put("sourceIds", List.of("1"));
    return point;
  }

  // 팀 DB do@ho.com의 expression 점수·가중치(2026-12-05 조회)
  private static Map<String, Object> doHoProfile() {
    Map<String, Object> profile = new LinkedHashMap<>();
    profile.put("expression.formality", point("17.31", 10));
    profile.put("expression.directness", point("80.95", 40));
    profile.put("expression.certainty", point("58.76", 10));
    profile.put("expression.sentence_length", point("36.87", 20));
    profile.put("expression.detail", point("71.90", 20));
    profile.put("expression.point_first", point(null, 0));
    profile.put("expression.examples", point("74.19", 16));
    profile.put("expression.metaphors", point("58.75", 8));
    profile.put("expression.humor", point("79.38", 8));
    profile.put("expression.irony", point("90.00", 3));
    profile.put("expression.emotion_words", point("67.62", 10));
    profile.put("expression.emphasis", point("66.63", 10));
    profile.put("expression.hedging", point("80.00", 3));
    profile.put("expression.questions", point("76.95", 10));
    profile.put("expression.clarification", point("77.94", 17));
    profile.put("expression.terminology", point("72.60", 10));
    profile.put("expression.slang", point("74.95", 10));
    profile.put("expression.emoji", point("40.00", 3));
    profile.put("expression.structure", point("80.00", 3));
    profile.put("expression.personal_examples", point("89.86", 40));
    profile.put("values.honesty", point("95.00", 40));
    return profile;
  }

  @Test
  void picksDistinctWellSupportedElementsStrongestFirst() {
    List<String> lines = SpeakingStyle.buildStyleInstructions(doHoProfile());
    assertEquals(SpeakingStyle.MAX_LINES, lines.size());
    // 근거 가중치 × 50에서 떨어진 정도가 가장 큰 개인 경험 인용(40×39.86)과 직설성(40×30.95)이 앞선다.
    assertEquals("인용한 기록 속 내 경험을 예로 들어 설명해.", lines.get(0));
    assertEquals("돌려 말하지 않고 하고 싶은 말을 바로 해.", lines.get(1));
    assertTrue(lines.contains("반말·비격식 어미로 말해."));
    assertTrue(lines.contains("일상 구어체로 편하게 말해."));
  }

  @Test
  void skipsMiddleScoresLowWeightsConflictingAndNonExpressionElements() {
    List<String> lines = SpeakingStyle.buildStyleInstructions(doHoProfile());
    // 문장 길이 36.87은 중간값, 반어·완곡은 가중치 3, 질문 사용은 되묻지 않기 규칙과 충돌, values.*는 말투가 아니다.
    assertFalse(lines.contains("문장을 짧게 끊어 말해."));
    assertFalse(lines.contains("가끔 반어적인 말투를 섞어."));
    assertFalse(lines.contains("단정하기보다 완곡하게 말해."));
    assertTrue(lines.stream().noneMatch(line -> line.contains("질문")));
    // 분석 이유 문장(기록 내용)은 지시문에 들어가지 않는다.
    assertTrue(lines.stream().noneMatch(line -> line.contains("분석 이유")));
  }

  @Test
  void emptyWhenProfileHasNoExpressionScores() {
    Map<String, Object> empty = new LinkedHashMap<>();
    empty.put("expression.formality", point(null, 0));
    assertTrue(SpeakingStyle.buildStyleInstructions(empty).isEmpty());
    assertTrue(SpeakingStyle.buildStyleInstructions(null).isEmpty());
  }
}
