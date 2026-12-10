package com.example.everme.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;

// Responses API의 추론·도구 호출 항목을 보존하는 Spring AI 모델 어댑터다.
public final class ResponsesChatModel implements ChatModel {
    // 필드
    public static final String RAW_RESPONSE = "everme.responses.raw";
    private final AiTransport transport;

    // Responses 요청을 보낼 HTTP 처리 객체를 보관한다.
    public ResponsesChatModel(AiTransport transport) {
        this.transport = transport;
    }

    // 요청을 Responses 형식으로 보내고 답변·도구 호출·사용량을 Spring AI 형식으로 바꾼다.
    @Override
    public ChatResponse call(Prompt prompt) {
        if (!(prompt.getOptions() instanceof ResponsesOptions options)) {
            throw new IllegalArgumentException("Responses options required");
        }
        Map<String, Object> raw = transport.executeRequest("/responses",
                options.requestBody(prompt.getSystemMessage().getText(), false));
        if (raw == null || !"completed".equals(JsonUtils.text(raw.get("status")))) {
            throw ApiException.badGateway("모델 응답이 완료되지 않았습니다.");
        }
        ArrayList<ToolCall> calls = new ArrayList<AssistantMessage.ToolCall>();
        StringBuilder text = new StringBuilder();
        for (Object itemValue : JsonUtils.list(raw.get("output"))) {
            Map<String, Object> item = JsonUtils.map(itemValue);
            if ("function_call".equals(JsonUtils.text(item.get("type")))) {
                calls.add(
                        new AssistantMessage.ToolCall(
                                JsonUtils.text(item.get("call_id")),
                                "function",
                                JsonUtils.text(item.get("name")),
                                JsonUtils.text(item.get("arguments"))));
            }
            for (Object content : JsonUtils.list(item.get("content"))) {
                if ("refusal".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
                    throw ApiException.badGateway("모델이 요청을 거절했습니다.");
                }
                if ("output_text".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
                    text.append(JsonUtils.text(JsonUtils.path(content, "text")));
                }
            }
        }
        Map<String, Object> usage = JsonUtils.map(raw.get("usage"));
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .model(options.getModel())
                .id(JsonUtils.text(raw.get("id")))
                .usage(
                        new DefaultUsage(
                                JsonUtils.integer(usage.get("input_tokens")),
                                JsonUtils.integer(usage.get("output_tokens")),
                                null,
                                usage))
                .keyValue(RAW_RESPONSE, JsonUtils.copy(raw))
                .build();
        return new ChatResponse(
                List.of(
                        new Generation(
                                AssistantMessage.builder().content(text.toString()).toolCalls(calls).build())),
                metadata);
    }
}
