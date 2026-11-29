package com.example.everme.lab.dto;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;

// 카탈로그·실행 상태·분석·도구 출처처럼 가변적인 실험 결과의 응답 DTO다.
public final class LabResponse {
  private final Map<String, Object> values;

  public LabResponse(Map<String, Object> values) {
    this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
  }

  // 기존 최상위 JSON 필드를 유지하고 불필요한 values 중첩을 만들지 않는다.
  @JsonAnyGetter
  public Map<String, Object> values() {
    return values;
  }
}
