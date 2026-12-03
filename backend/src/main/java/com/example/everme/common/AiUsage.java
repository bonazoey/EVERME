package com.example.everme.common;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.everme.ai.Ai;

// 여러 업무에서 동일하게 표시하는 모델 사용량 값이다.
public final class AiUsage {
  private AiUsage() {}

  public static Map<String, Object> metrics(Ai.Result result) {
    Map<String, Object> metrics = new LinkedHashMap<>();
    metrics.put("model", result.model());
    metrics.put("inputTokens", result.inputTokens());
    metrics.put("outputTokens", result.outputTokens());
    metrics.put("elapsedMs", result.elapsedMs());
    metrics.put("cachedTokens", result.cachedTokens());
    metrics.put("retries", result.retries());
    return metrics;
  }

}
