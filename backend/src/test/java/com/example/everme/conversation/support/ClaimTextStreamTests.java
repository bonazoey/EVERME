package com.example.everme.conversation.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

// 대변인 답변 JSON 조각에서 claims 문장만 골라 초안을 만드는지 확인한다.
class ClaimTextStreamTests {
  private final ObjectMapper json = new ObjectMapper();

  private List<String> feed(String whole, int size) {
    List<String> drafts = new ArrayList<>();
    ClaimTextStream stream = new ClaimTextStream(json, drafts::add);
    for (int i = 0; i < whole.length(); i += size) stream.accept(whole.substring(i, Math.min(whole.length(), i + size)));
    return drafts;
  }

  @Test
  void joinsClaimTextsAndSkipsOtherFields() {
    String whole = "{\"stage\":\"MEMORY\",\"candidates\":[{\"answer\":\"후보\",\"reasoning\":\"이유\"}],"
        + "\"claims\":[{\"type\":\"FACT\",\"text\":\"프리렌을 좋아해.\",\"evidenceIds\":[\"1\"]},"
        + "{\"evidenceIds\":[],\"text\":\"요즘도 \\\"보는지\\\"는 몰라\\n.\",\"type\":\"NOTE\"}],"
        + "\"uncertainty\":{\"note\":\"메모\"}}";
    List<String> drafts = feed(whole, 3);
    assertThat(drafts.getLast()).isEqualTo("프리렌을 좋아해. 요즘도 \"보는지\"는 몰라\n.");
    assertThat(drafts).allSatisfy(draft -> assertThat(draft).doesNotContain("후보", "이유", "메모"));
    // 조각마다 초안이 앞에서부터 자라기만 한다.
    for (int i = 1; i < drafts.size(); i++) assertThat(drafts.get(i)).startsWith(drafts.get(i - 1).stripTrailing());
  }

  @Test
  void waitsForCutEscapes() {
    List<String> drafts = feed("{\"claims\":[{\"text\":\"\\uD504\\uB9AC\\uB80C\"}]}", 1);
    assertThat(drafts.getLast()).isEqualTo("프리렌");
    assertThat(drafts).allSatisfy(draft -> assertThat(draft).doesNotContain("\\"));
  }
}
