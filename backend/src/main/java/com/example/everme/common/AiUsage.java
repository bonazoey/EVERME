package com.example.everme.common;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.everme.ai.Ai;

// 여러 업무에서 동일하게 표시하는 모델 사용량 값이다.
public final class AiUsage {
    // 객체를 만들지 않고 정적 메소드로만 사용하도록 생성자를 막는다.
    private AiUsage() {
    }

    // AI 호출 결과에서 모델명·토큰 수·처리 시간·재시도 횟수를 응답용으로 모은다.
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
