package com.example.everme.clone.support;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class Validation {
    // 필드
    private final Catalog catalog;

    // 생성자
    public Validation(Catalog catalog) {
        this.catalog = catalog;
    }

    public static void text(String text, int max, String name) {
        if (text == null || text.isBlank() || text.length() > max) {
            throw ApiException.badRequest(name + "을 확인해 주세요.");
        }
    }

    public static BigDecimal score(Object value) {
        if (!JsonUtils.isNumber(value)
                || JsonUtils.decimal(value).compareTo(BigDecimal.ZERO) < 0
                || JsonUtils.decimal(value).compareTo(new BigDecimal("100")) > 0
                || JsonUtils.decimal(value).stripTrailingZeros().scale() > 2) {
            throw ApiException.badGateway("점수는 소수 둘째 자리 이내의 0~100이어야 합니다.");
        }
        return JsonUtils.decimal(value);
    }

    private static void sources(Object ids, Set<String> allowed) {
        if (!JsonUtils.isList(ids) || JsonUtils.list(ids).isEmpty()) {
            throw ApiException.badGateway("근거 발언이 필요합니다.");
        }
        HashSet<String> used = new HashSet<String>();
        for (Object id : JsonUtils.list(ids)) {
            if (!JsonUtils.isText(id) || !allowed.contains(id.toString()) || !used.add(id.toString())) {
                throw ApiException.badGateway("유효하지 않거나 중복된 사용자 근거입니다.");
            }
        }
    }

    public void analysis(Map<String, Object> data, Set<String> allowed) {
        analysis(data, allowed, 40);
    }

    public void analysis(Map<String, Object> data, Set<String> allowed, int maxMemories) {
        if (!JsonUtils.isList(data.get("observations")) || !JsonUtils.isList(data.get("memories"))) {
            throw ApiException.badGateway("분석 응답 형식 오류입니다.");
        }
        List<Object> observations = JsonUtils.list(data.get("observations"));
        List<Object> memories = JsonUtils.list(data.get("memories"));
        if (observations.size() > 140 || memories.size() > maxMemories) {
            throw ApiException.badGateway("분석 결과가 너무 많습니다.");
        }
        HashSet<String> seen = new HashSet<String>();
        for (Object pointValue : observations) {
            Map<String, Object> point = JsonUtils.map(pointValue);
            String code = JsonUtils.text(point.get("code"));
            catalog.getElementDefinition(code);
            if (!seen.add(code)) {
                throw ApiException.badGateway("분석 요소가 중복되었습니다.");
            }
            score(point.get("score"));
            Object weight = point.get("strength");
            if (!JsonUtils.isIntegral(weight)
                    || JsonUtils.integer(weight) < 1
                    || JsonUtils.integer(weight) > 3) {
                throw ApiException.badGateway("근거 강도 오류입니다.");
            }
            sources(point.get("sourceIds"), allowed);
            String reason = JsonUtils.text(point.get("reason"));
            if (reason.isBlank() || reason.length() > 2000) {
                throw ApiException.badGateway("분석 근거 설명 오류입니다.");
            }
        }
        for (Object memoryValue : memories) {
            Map<String, Object> memory = JsonUtils.map(memoryValue);
            if (!Set.of(
                    "FACT",
                    "EXPERIENCE",
                    "PREFERENCE",
                    "CONDITIONAL_PREFERENCE",
                    "VALUE",
                    "HABIT",
                    "GOAL",
                    "RELATIONSHIP")
                    .contains(JsonUtils.text(memory.get("kind")))) {
                throw ApiException.badGateway("기억 유형 오류입니다.");
            }
            sources(memory.get("sourceIds"), allowed);
            String content = JsonUtils.text(memory.get("content"));
            if (content.isBlank() || content.length() > 3000) {
                throw ApiException.badGateway("기억 내용 오류입니다.");
            }
        }
    }

    /** Deterministic server-side accumulation, with per-element caps. */

}
