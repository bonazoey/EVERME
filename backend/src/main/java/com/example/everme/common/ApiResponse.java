package com.example.everme.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;

// 카탈로그·실행 상태·분석·도구 출처처럼 가변적인 실험 결과의 응답 DTO다.
public final class ApiResponse {
    private final Map<String, Object> values;

    // 응답 필드를 복사하고 최상위 항목의 추가·삭제·교체를 막는다.
    public ApiResponse(Map<String, Object> values) {
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    // values로 감싸지 않고 보관한 필드를 JSON 응답의 최상위에 내보낸다.
    @JsonAnyGetter
    public Map<String, Object> values() {
        return values;
    }
}
