package com.example.everme.clone.support;

import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Getter;

// LLM 분석과 결과 저장 사이에 전달하는 고정된 대화 구간이다.
@Getter
@AllArgsConstructor
public class AnalysisSegment {
    private final Long sessionId;
    private final int start;
    private final int end;
    private final List<Map<String, Object>> turns;
    private final Set<String> sourceIds;
    private final List<Object> sources;
}
