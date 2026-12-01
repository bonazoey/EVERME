package com.example.everme.common;

import java.util.Map;
import java.util.Set;

// 자동 실행이 점유한 사용자 데이터의 수동 변경 가능 여부를 판단한다.
public final class RunPolicy {
  public static final String PIPELINE_MODE = "single-session-pipeline-v1";
  private RunPolicy() {}

  public static void checkManual(Map<String, Object> state, boolean automatic) {
    String status = JsonUtils.text(state.get("status"));
    if (!automatic && (Set.of("running", "stopping").contains(status)
        || (PIPELINE_MODE.equals(JsonUtils.text(state.get("mode")))
            && Set.of("paused", "failed").contains(status)))) {
      throw ApiException.conflict("미완료 자동 실행이 있어 수동 변경할 수 없습니다. 먼저 재개해 완료해 주세요.");
    }
  }
}
