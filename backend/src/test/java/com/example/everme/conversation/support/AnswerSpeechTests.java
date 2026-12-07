package com.example.everme.conversation.support;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// 음성으로 읽을 때 추론 문장 앞 표현이 문장 말투(반말·존댓말)를 따르는지 확인한다.
class AnswerSpeechTests {

  private static Map<String, Object> answer(String level, Map<String, Object>... claims) {
    return Map.of("claims", List.of(claims), "uncertainty", Map.of("level", level, "note", ""));
  }

  private static Map<String, Object> claim(String type, String text) {
    return Map.of("type", type, "text", text);
  }

  @Test
  void casualInferenceGetsCasualPrefixAndNote() {
    String speech = AnswerClaims.speech(answer("MODERATE",
        claim("FACT", "좋아하는 행사도 사람이 몰리면 잠깐 밖에 나가 있어."),
        claim("INFERENCE", "관심 있는 축제라면 갈 수도 있을 것 같아.")));
    assertEquals("좋아하는 행사도 사람이 몰리면 잠깐 밖에 나가 있어. 내 생각엔 관심 있는 축제라면 갈 수도 있을 것 같아. 일부는 확실하지 않아.", speech);
  }

  @Test
  void formalInferenceGetsFormalPrefixAndNote() {
    String speech = AnswerClaims.speech(answer("UNCERTAIN",
        claim("INFERENCE", "관심 있는 축제라면 가실 것 같아요."),
        claim("INFERENCE", "상황에 따라 다를 수 있습니다.")));
    assertEquals("제 추측으로는 관심 있는 축제라면 가실 것 같아요. 제 추측으로는 상황에 따라 다를 수 있습니다. 확실하지 않은 내용이에요.", speech);
  }

  @Test
  void keepsExistingPrefix() {
    String speech = AnswerClaims.speech(answer("CERTAIN", claim("INFERENCE", "내 생각엔 갈 것 같아.")));
    assertEquals("내 생각엔 갈 것 같아.", speech);
  }
}
