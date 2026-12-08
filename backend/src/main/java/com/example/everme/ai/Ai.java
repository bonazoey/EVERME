package com.example.everme.ai;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;


import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

/**
 * 서비스가 의존하는 LLM 기능 인터페이스. 구현은 OpenAiClient, 테스트는 가짜 구현을 쓴다.
 *
 * <p>structured: JSON 스키마 응답, respond: 도구 호출 응답(원본), embed: 임베딩, models: 설정 조회. JSON은 모두
 * Map(객체)·List(배열)로 주고받는다.
 */
public interface Ai {
  // 구조화 호출 한 번의 결과와 사용량 (AiUsage.metrics로 응답에 포함)
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  static class Result {
    private Map<String, Object> data;
    private String model;
    private long inputTokens;
    private long outputTokens;
    private long elapsedMs;
    private long cachedTokens;
    private int retries;

    public Map<String, Object> data() {
      return data;
    }

    public String model() {
      return model;
    }

    public long inputTokens() {
      return inputTokens;
    }

    public long outputTokens() {
      return outputTokens;
    }

    public long elapsedMs() {
      return elapsedMs;
    }

    public long cachedTokens() {
      return cachedTokens;
    }

    public int retries() {
      return retries;
    }

  }

  Result structured(
      String stage, String instructions, Map<String, Object> input, Map<String, Object> schema);

  // 영속 평가의 고정 모델 설정을 사용한다. 기본 구현은 설정 변경을 허용하지 않는다.
  default Result structured(String stage, String instructions, Map<String, Object> input,
      Map<String, Object> schema, Map<String, Object> configuration) {
    if (!configuration.equals(models())) throw new IllegalStateException("평가 모델 설정이 변경되었습니다.");
    return structured(stage, instructions, input, schema);
  }

  default Result streamStructured(String stage, String instructions, Map<String, Object> input,
      Map<String, Object> schema, Consumer<String> onChunk) {
    throw new UnsupportedOperationException("Streaming is unavailable");
  }

  Map<String, Object> respond(
      String instructions,
      List<Object> input,
      Map<String, Object> schema,
      List<Map<String, Object>> tools);

  // 도구와 최종 구조화 답변을 같은 Responses 흐름에서 스트리밍한다.
  default Map<String, Object> streamRespond(String instructions, List<Object> input,
      Map<String, Object> schema, List<Map<String, Object>> tools, Consumer<String> onChunk,
      BooleanSupplier cancelled) {
    throw new UnsupportedOperationException("Responses streaming is unavailable");
  }

  List<float[]> embed(List<String> texts);

  Map<String, Object> models();
}
