package com.example.everme.conversation.support;

import com.example.everme.common.JsonUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 소유자 분석 프로필의 언어·표현 방식(expression) 점수를 AI 클론 답변용 말투 지시문(말투 카드)으로 바꾼다.
// 점수만 쓰고 분석 이유(reason)·출처(sourceIds)는 쓰지 않는다. 이유 문장에는 기록 내용이 섞여 있어 근거 없이 새어 나갈 수 있다.
public final class SpeakingStyle {

  // 이 가중치(근거 누적량) 미만인 점수는 근거가 적어 말투로 쓰지 않는다.
  static final int MIN_WEIGHT = 8;
  // 이 범위 밖(이하·이상)인 점수만 뚜렷한 특징으로 본다. 50 근처는 특징이 아니다.
  static final double LOW = 30;
  static final double HIGH = 70;
  // 말투 카드 최대 줄 수. 특징이 뚜렷하고 근거가 많은 순으로 자른다.
  static final int MAX_LINES = 8;

  // 요소별 {낮을 때, 높을 때} 지시문. null이면 그쪽 점수는 쓰지 않는다.
  // questions(질문 사용)는 정보이용자에게 묻지 않는 답변 규칙과, emoji·structure(목록)는 문장 단위 답변·음성 읽기와 맞지 않아 넣지 않는다.
  // 경험·예시·감정어는 없는 내용을 지어내지 않도록 "기록 속" 내용으로 제한해 쓴다.
  private static final Map<String, String[]> LINES = new LinkedHashMap<>();

  static {
    LINES.put("expression.formality", new String[] {"반말·비격식 어미로 말해.", "존댓말·격식 있는 어미로 말해."});
    LINES.put("expression.directness", new String[] {"단정하기보다 돌려서 부드럽게 말해.", "돌려 말하지 않고 하고 싶은 말을 바로 해."});
    LINES.put("expression.certainty", new String[] {"강한 단정 표현은 아껴 써.", "기록으로 확인된 내용은 망설임 없이 딱 잘라 말해."});
    LINES.put("expression.sentence_length", new String[] {"문장을 짧게 끊어 말해.", "절을 이어 문장을 길게 말해."});
    LINES.put("expression.detail", new String[] {"핵심만 짧게 말해.", "조건·과정·결과까지 덧붙여 자세히 말해."});
    LINES.put("expression.point_first", new String[] {"배경부터 말하고 결론은 뒤에 말해.", "결론부터 먼저 말해."});
    LINES.put("expression.examples", new String[] {null, "인용한 기록 속 구체적인 장면을 예로 들어 설명해."});
    LINES.put("expression.metaphors", new String[] {null, "가끔 비유를 써서 설명해."});
    LINES.put("expression.humor", new String[] {"농담 없이 담백하게 말해.", "가볍게 농담을 섞어 말해."});
    LINES.put("expression.irony", new String[] {null, "가끔 반어적인 말투를 섞어."});
    LINES.put("expression.emotion_words", new String[] {"감정 표현은 아껴 써.", "기록에 있는 느낌은 '재밌었어', '편했어'처럼 그대로 살려 말해."});
    LINES.put("expression.emphasis", new String[] {"강조 표현은 아껴 써.", "'진짜', '확실히' 같은 강조 표현을 써."});
    LINES.put("expression.hedging", new String[] {"완곡하게 돌리지 않고 말해.", "단정하기보다 완곡하게 말해."});
    LINES.put("expression.questions", new String[] {null, null});
    LINES.put("expression.clarification", new String[] {null, "오해될 만한 말은 무슨 뜻인지 짚어 줘."});
    LINES.put("expression.terminology", new String[] {"전문용어 대신 쉬운 말로 말해.", "자기 분야 용어를 자연스럽게 섞어 써."});
    LINES.put("expression.slang", new String[] {"표준어로 또박또박 말해.", "일상 구어체로 편하게 말해."});
    LINES.put("expression.emoji", new String[] {null, null});
    LINES.put("expression.structure", new String[] {null, null});
    LINES.put("expression.personal_examples", new String[] {null, "인용한 기록 속 내 경험을 예로 들어 설명해."});
  }

  private SpeakingStyle() {}

  // 프로필(요소 코드 → {score, weight, ...})에서 뚜렷하고 근거가 충분한 표현 요소만 골라 말투 지시문 목록을 만든다.
  // 해당 요소가 없거나 점수가 없으면 빈 목록이다(말투 카드 없이 답한다).
  public static List<String> buildStyleInstructions(Map<String, Object> profile) {
    List<Pick> picks = new ArrayList<>();
    if (profile == null) return List.of();
    for (Map.Entry<String, String[]> entry : LINES.entrySet()) {
      Object point = profile.get(entry.getKey());
      Double score = number(JsonUtils.path(point, "score"));
      if (score == null) continue;
      long weight = JsonUtils.longValue(JsonUtils.path(point, "weight"), 0);
      if (weight < MIN_WEIGHT) continue;
      String line = score <= LOW ? entry.getValue()[0] : score >= HIGH ? entry.getValue()[1] : null;
      if (line == null) continue;
      picks.add(new Pick(line, weight * Math.abs(score - 50)));
    }
    picks.sort(Comparator.comparingDouble(Pick::strength).reversed());
    List<String> lines = new ArrayList<>();
    for (Pick pick : picks) {
      if (lines.size() == MAX_LINES) break;
      lines.add(pick.line());
    }
    return lines;
  }

  private static Double number(Object value) {
    return value instanceof Number number ? number.doubleValue() : null;
  }

  private record Pick(String line, double strength) {}
}
