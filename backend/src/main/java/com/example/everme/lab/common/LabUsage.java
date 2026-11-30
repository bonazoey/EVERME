package com.example.everme.lab.common;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

import com.example.everme.lab.ai.LabAi;

// 여러 업무에서 동일하게 표시하는 모델 사용량 값이다.
public final class LabUsage {
  private LabUsage() {}

  public static Map<String, Object> metrics(LabAi.Result result) {
    Map<String, Object> metrics = new LinkedHashMap<>();
    metrics.put("model", result.model());
    metrics.put("inputTokens", result.inputTokens());
    metrics.put("outputTokens", result.outputTokens());
    metrics.put("elapsedMs", result.elapsedMs());
    metrics.put("cachedTokens", result.cachedTokens());
    metrics.put("retries", result.retries());
    return metrics;
  }

  // 모델 호출 시간의 합은 병행 실행의 실제 경과 시간과 구분해 누적한다.
  public static void accumulate(Map<String, Object> state, Map<String, Object> metrics) {
    for (String name : List.of("inputTokens", "outputTokens", "cachedTokens")) {
      state.put(name, LabJson.longValue(state.get(name)) + LabJson.longValue(metrics.get(name)));
    }
    state.put("llmElapsedMs",
        LabJson.longValue(state.get("llmElapsedMs")) + LabJson.longValue(metrics.get("elapsedMs")));
    state.put("elapsedMs", LabJson.longValue(state.get("llmElapsedMs")));
    state.put("heartbeatAt", System.currentTimeMillis());
  }
}
