package com.example.everme.common;

import java.util.Map;
import java.util.List;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.stereotype.Component;
import com.example.everme.ai.ResponsesOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

// AI 요청·응답과 대시보드 데이터를 한 줄 로그 문자열로 바꾼다.
@Component
public final class LogFormatter {
    private final ObjectMapper json;

    // 로그 내용을 JSON 문자열로 바꿀 도구를 보관한다.
    public LogFormatter(ObjectMapper json) {
        this.json = json;
    }

    // AI 요청의 지침·입력·옵션을 로그에 남길 문자열로 만든다.
    public String request(ChatClientRequest request) {
        StringBuilder text = new StringBuilder("LLM REQUEST");
        section(text, "CONTEXT", pretty(request.context()));
        for (Message message : request.prompt().getInstructions()) {
            section(text, message.getMessageType().name(), content(message.getText()));
        }
        ChatOptions options = request.prompt().getOptions();
        if (options instanceof ResponsesOptions responses) {
            section(text, "RESPONSES INPUT", pretty(protocolView(responses.getInput())));
            Map<String, Object> settings = JsonUtils.object();
            settings.put("model", responses.getModel());
            settings.put("reasoningEffort", responses.getEffort());
            settings.put("schema", responses.getSchema());
            settings.put("tools", responses.getTools());
            section(text, "MODEL OPTIONS", pretty(settings));
        } else {
            section(text, "MODEL OPTIONS", pretty(options));
        }
        return text.toString();
    }

    // AI 응답의 답변·도구 호출·사용량을 로그에 남길 문자열로 만든다.
    public String response(ChatResponse response) {
        StringBuilder text = new StringBuilder("LLM RESPONSE");
        if (response == null) {
            return text.append(" | empty=true").toString();
        }
        for (Generation result : response.getResults()) {
            section(text, "ASSISTANT", content(result.getOutput().getText()));
            if (result.getOutput().hasToolCalls()) {
                section(text, "TOOL CALLS", pretty(protocolView(JsonUtils.convert(json, result.getOutput().getToolCalls()))));
            }
        }
        Map<String, Object> metadata = JsonUtils.object();
        metadata.put("model", response.getMetadata().getModel());
        metadata.put("usage", response.getMetadata().getUsage());
        section(text, "METADATA", pretty(metadata));
        return text.toString();
    }

    // 로그 사본에서 통신 연결용 ID만 빼고 실제 원문과 근거 ID는 유지한다.
    private Object protocolView(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = JsonUtils.object();
            String type = JsonUtils.text(map.get("type"));
            boolean protocolItem = java.util.Set.of("function", "function_call", "function_call_output", "reasoning", "message").contains(type);
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = entry.getKey().toString();
                if (java.util.Set.of("call_id", "item_id", "response_id", "requestId", "callId").contains(key)) continue;
                if (protocolItem && "id".equals(key)) continue;
                copy.put(key, protocolView(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new java.util.ArrayList<>();
            for (Object item : list) copy.add(protocolView(item));
            return copy;
        }
        return value;
    }

    // 값을 한 줄 JSON으로 만든다. 변환에 실패하면 안내 문자열을 돌려준다.
    public String pretty(Object value) {
        try {
            return json.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsString(value);
        } catch (Exception ignored) {
            return "(unable to format log value)";
        }
    }

    // 로그 문자열에 제목과 값을 한 항목으로 덧붙인다.
    private void section(StringBuilder text, String title, String value) {
        text.append(" | ").append(title).append('=').append(value);
    }

    // 내용이 JSON 객체·목록이면 정리해서 출력하고 일반 글이면 문자열로 출력한다.
    private String content(String value) {
        if (value == null) {
            return pretty("");
        }
        try {
            Object node = json.readValue(value, Object.class);
            if (JsonUtils.isMap(node) || JsonUtils.isList(node)) {
                return pretty(node);
            }
        } catch (Exception ignored) {
        }
        return pretty(value);
    }

}
