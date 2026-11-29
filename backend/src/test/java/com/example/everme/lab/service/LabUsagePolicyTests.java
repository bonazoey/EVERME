package com.example.everme.lab.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabRunPolicy;
import com.example.everme.lab.common.LabUsage;

class LabUsagePolicyTests {
  @Test
  void accumulatesCallMetricsWithoutChangingWallClock() {
    Map<String, Object> state = new LinkedHashMap<>(Map.of(
        "inputTokens", 10L, "llmElapsedMs", 20L, "wallElapsedMs", 5L));
    LabUsage.accumulate(state, Map.of(
        "inputTokens", 3, "outputTokens", 2, "cachedTokens", 1, "elapsedMs", 7));
    assertEquals(13L, state.get("inputTokens"));
    assertEquals(2L, state.get("outputTokens"));
    assertEquals(1L, state.get("cachedTokens"));
    assertEquals(27L, state.get("llmElapsedMs"));
    assertEquals(27L, state.get("elapsedMs"));
    assertEquals(5L, state.get("wallElapsedMs"));
  }

  @Test
  void unfinishedPipelineBlocksManualChangesButAllowsWorker() {
    Map<String, Object> state = Map.of("status", "paused", "mode", LabRunPolicy.PIPELINE_MODE);
    assertThrows(LabException.class, () -> LabRunPolicy.checkManual(state, false));
    LabRunPolicy.checkManual(state, true);
    LabRunPolicy.checkManual(Map.of("status", "completed"), false);
  }
}
