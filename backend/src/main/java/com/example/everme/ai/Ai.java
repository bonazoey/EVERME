package com.example.everme.ai;

import java.util.function.BooleanSupplier;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 서비스가 의존하는 LLM 기능 인터페이스. 구현은 OpenAiClient, 테스트는 가짜 구현을 쓴다.
 *
 * <p>
 * structured: JSON 스키마 응답, respond: 도구 호출 응답(원본), embed: 임베딩, models: 설정 조회.
 * JSON은 모두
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

        // AI가 만든 JSON 결과를 돌려준다.
        public Map<String, Object> data() {
            return data;
        }

        // 결과 생성에 사용한 모델명을 돌려준다.
        public String model() {
            return model;
        }

        // 입력에 사용한 토큰 수를 돌려준다.
        public long inputTokens() {
            return inputTokens;
        }

        // 출력에 사용한 토큰 수를 돌려준다.
        public long outputTokens() {
            return outputTokens;
        }

        // 호출에 걸린 시간을 밀리초로 돌려준다.
        public long elapsedMs() {
            return elapsedMs;
        }

        // 캐시에서 재사용한 입력 토큰 수를 돌려준다.
        public long cachedTokens() {
            return cachedTokens;
        }

        // 요청을 다시 시도한 횟수를 돌려준다.
        public int retries() {
            return retries;
        }

    }

    // 현재 모델 설정으로 지정한 JSON 형식의 결과를 받는다.
    Result structured(
            String stage, String instructions, Map<String, Object> input, Map<String, Object> schema);

    // 저장된 모델 설정으로 요청한다. 기본 구현은 현재 설정과 다르면 실행을 막는다.
    default Result structured(String stage, String instructions, Map<String, Object> input,
            Map<String, Object> schema, Map<String, Object> configuration) {
        if (!configuration.equals(models()))
            throw new IllegalStateException("평가 모델 설정이 변경되었습니다.");
        return structured(stage, instructions, input, schema);
    }

    // JSON 결과가 생성되는 동안 조각을 전달하고 마지막에 전체 결과를 돌려준다.
    default Result streamStructured(String stage, String instructions, Map<String, Object> input,
            Map<String, Object> schema, Consumer<String> onChunk) {
        throw new UnsupportedOperationException("Streaming is unavailable");
    }

    // 도구 호출과 답변이 포함된 원본 응답을 받는다.
    Map<String, Object> respond(
            String instructions,
            List<Object> input,
            Map<String, Object> schema,
            List<Map<String, Object>> tools);

    // 답변 조각을 전달하며 도구 호출이 담긴 원본 응답을 받는다. 취소 요청도 확인한다.
    default Map<String, Object> streamRespond(String instructions, List<Object> input,
            Map<String, Object> schema, List<Map<String, Object>> tools, Consumer<String> onChunk,
            BooleanSupplier cancelled) {
        throw new UnsupportedOperationException("Responses streaming is unavailable");
    }

    // 문장을 검색과 비교에 사용할 숫자 벡터로 바꾼다.
    List<float[]> embed(List<String> texts);

    // 현재 모델과 추론 설정을 돌려준다.
    Map<String, Object> models();
}
