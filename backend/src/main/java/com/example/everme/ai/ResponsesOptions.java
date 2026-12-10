package com.example.everme.ai;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.prompt.ChatOptions;

import com.example.everme.common.JsonUtils;

// 요청별 Responses 옵션을 보관하며 대화 정보를 싱글턴에 저장하지 않는다.
@Data
@NoArgsConstructor
public class ResponsesOptions implements ChatOptions {
    private String model;
    private String effort;
    private List<Object> input;
    private Map<String, Object> schema;
    private List<Map<String, Object>> tools;

    // 호출할 모델과 입력·도구·응답 형식을 복사해 보관한다.
    public ResponsesOptions(String model, String effort, List<Object> input, Map<String, Object> schema,
            List<Map<String, Object>> tools) {
        this.model = model;
        this.effort = effort;
        this.input = JsonUtils.copy(input);
        this.schema = JsonUtils.copy(schema);
        List<Map<String, Object>> copiedTools = new ArrayList<>(tools.size());
        for (Map<String, Object> tool : tools) {
            copiedTools.add(JsonUtils.copy(tool));
        }
        this.tools = Collections.unmodifiableList(copiedTools);
    }

    // 모델·입력·도구 설정을 일반 호출과 스트리밍이 함께 쓰는 요청 본문으로 만든다.
    Map<String, Object> requestBody(String instructions, boolean streaming) {
        Map<String, Object> body = JsonUtils.object();
        body.put("model", model);
        body.put("store", false);
        if (streaming)
            body.put("stream", true);
        if (!effort.isBlank())
            body.put("reasoning", Map.of("effort", effort));
        body.put("instructions", instructions);
        body.put("input", input);
        body.put("tools", tools);
        body.put("parallel_tool_calls", false);
        body.put("text",
                Map.of("format", Map.of("type", "json_schema", "name", "everme", "strict", true, "schema", schema)));
        return body;
    }

    // 이 어댑터에서는 빈도 벌점을 지정하지 않는다.
    public Double getFrequencyPenalty() {
        return null;
    }

    // 이 어댑터에서는 최대 출력 토큰을 지정하지 않는다.
    public Integer getMaxTokens() {
        return null;
    }

    // 이 어댑터에서는 새 주제 유도 값을 지정하지 않는다.
    public Double getPresencePenalty() {
        return null;
    }

    // 이 어댑터에서는 생성 중단 문자열을 지정하지 않는다.
    public List<String> getStopSequences() {
        return null;
    }

    // 이 어댑터에서는 무작위성 값을 지정하지 않는다.
    public Double getTemperature() {
        return null;
    }

    // 이 어댑터에서는 후보 단어 수를 지정하지 않는다.
    public Integer getTopK() {
        return null;
    }

    // 이 어댑터에서는 후보 확률 범위를 지정하지 않는다.
    public Double getTopP() {
        return null;
    }

    // 입력과 도구를 복사한 별도 옵션 객체를 만든다.
    @SuppressWarnings("unchecked")
    public <T extends ChatOptions> T copy() {
        return (T) new ResponsesOptions(model, effort, input, schema, tools);
    }
}
