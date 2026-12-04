package com.example.everme.support;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgeEvidenceTests {
  @Test
  void greetingNeedsNoSearchButFactOrInferenceStillNeedsEvidence() {
    for (String type : List.of("NOTE", "FACT", "INFERENCE")) {
      Map<String, Object> answer = Map.of("stage", "CHAT_CONTEXT", "evidenceIds", List.of(),
          "claims", List.of(Map.of("type", type, "text", "안녕하세요")), "reason", "인사에 답합니다.");
      if ("NOTE".equals(type)) assertDoesNotThrow(() -> new AnswerEvidence().describe(answer));
      else assertThrows(RuntimeException.class, () -> new AnswerEvidence().describe(answer));
    }
  }
}
