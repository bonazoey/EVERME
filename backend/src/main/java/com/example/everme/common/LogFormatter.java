package com.example.everme.common;

import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.MDC;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.stereotype.Component;

import com.example.everme.ai.ResponsesOptions;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.knuddels.jtokkit.api.EncodingType;

import lombok.extern.slf4j.Slf4j;

// AI 요청·응답과 일반 객체를 로그에서 읽기 쉽게 표시한다.
@Component
@Slf4j
public final class LogFormatter {
    // 필드
    private final ObjectMapper json;
    private final TokenCountEstimator tokenEstimator = new JTokkitTokenCountEstimator(EncodingType.O200K_BASE);

    // 생성자
    public LogFormatter(ObjectMapper json) {
        this.json = json;
    }

    // 측정 상태는 호출마다 새로 만들어 싱글턴 포매터에 요청별 상태가 섞이지 않도록 한다.
    public LlmTiming llmTiming(String stage, String model, String mode) {
        return new LlmTiming(stage, model, mode);
    }

    // 요청 준비·첫 텍스트 조각·완료·결과 변환 시간을 같은 호출 ID로 기록한다.
    public final class LlmTiming implements AutoCloseable {
        private final String stage;
        private final String model;
        private final String mode;
        private final String callId = UUID.randomUUID().toString();
        private final String requestId;
        private final long start = System.nanoTime();
        private final AtomicLong last = new AtomicLong(start);
        private final AtomicBoolean firstChunk = new AtomicBoolean();
        private boolean successful;

        private LlmTiming(String stage, String model, String mode) {
            this.stage = stage;
            this.model = model;
            this.mode = mode;
            String currentId = MDC.get("requestId");
            this.requestId = currentId == null ? callId : currentId;
            write("start", 0, 0);
        }

        public void mark(String event) {
            long now = System.nanoTime();
            write(event, now - last.getAndSet(now), now - start);
        }

        // ?? ?? ?? ??? ?? ?? ?? ????. ??? ?? ??? ????.
        public void input(String system, String input, Map<String, Object> schema,
                List<Map<String, Object>> tools, String reasoningEffort) {
            if (!log.isInfoEnabled())
                return;
            try {
                long systemTokens = tokenEstimator.estimate(system);
                long inputTokens = tokenEstimator.estimate(input);
                long schemaTokens = schema == null || schema.isEmpty() ? 0 : tokenEstimator.estimate(pretty(schema));
                long toolTokens = tools == null || tools.isEmpty() ? 0 : tokenEstimator.estimate(pretty(tools));
                log.info(
                        "llm event=input stage={} model={} mode={} requestId={} callId={} tokenizer=o200k_base estimatedInputTokens={} systemTokens={} inputTextTokens={} schemaTokens={} toolTokens={} includesProtocolOverhead=false reasoningEffort={}",
                        stage, model, mode, requestId, callId, systemTokens + inputTokens + schemaTokens + toolTokens,
                        systemTokens, inputTokens, schemaTokens, toolTokens,
                        reasoningEffort == null || reasoningEffort.isBlank() ? "default" : reasoningEffort);
            } catch (RuntimeException failure) {
                log.info(
                        "llm event=input stage={} model={} mode={} requestId={} callId={} estimatedInputTokens=unavailable",
                        stage, model, mode, requestId, callId);
            }
        }

        // API? ??? ?? ???? ????. ???? ??? ??? ????.
        public void usage(Usage usage) {
            if (!log.isInfoEnabled())
                return;
            try {
                if (usage == null || usage.getPromptTokens() == null || usage.getPromptTokens() <= 0) {
                    log.info("llm event=usage stage={} model={} mode={} requestId={} callId={} usageAvailable=false",
                            stage, model, mode, requestId, callId);
                    return;
                }
                Object nativeUsage = JsonUtils.convert(json, usage.getNativeUsage());
                Object cached = JsonUtils.path(nativeUsage, "prompt_tokens_details", "cached_tokens");
                if (cached == null)
                    cached = JsonUtils.path(nativeUsage, "input_tokens_details", "cached_tokens");
                log.info(
                        "llm event=usage stage={} model={} mode={} requestId={} callId={} usageAvailable=true actualInputTokens={} outputTokens={} cachedInputTokens={}",
                        stage, model, mode, requestId, callId, usage.getPromptTokens(), usage.getCompletionTokens(),
                        cached == null ? "unavailable" : cached);
            } catch (RuntimeException failure) {
                log.info("llm event=usage stage={} model={} mode={} requestId={} callId={} usageAvailable=false",
                        stage, model, mode, requestId, callId);
            }
        }

        // 호출부에서 빈 메타데이터 조각은 제외하고, 첫 텍스트 조각의 도착만 기록한다.
        public void firstChunk() {
            if (firstChunk.compareAndSet(false, true)) {
                long elapsed = System.nanoTime() - start;
                write("first_chunk", elapsed, elapsed);
            }
        }

        public void success() {
            successful = true;
        }

        private void write(String event, long elapsed, long total) {
            log.info("llm event={} stage={} model={} mode={} requestId={} callId={} elapsedMs={} totalMs={}",
                    event, stage, model, mode, requestId, callId, elapsed / 1_000_000, total / 1_000_000);
        }

        @Override
        public void close() {
            log.info("llm event=end stage={} model={} mode={} requestId={} callId={} outcome={} totalMs={}",
                    stage, model, mode, requestId, callId, successful ? "success" : "failure",
                    (System.nanoTime() - start) / 1_000_000);
        }
    }

    // 모델 요청을 처리하는 메소드
    public String request(ChatClientRequest request) {
        StringBuilder text = new StringBuilder("LLM REQUEST");
        section(text, "CONTEXT", pretty(request.context()));
        for (Message message : request.prompt().getInstructions()) {
            section(text, message.getMessageType().name(), content(message.getText()));
        }
        ChatOptions options = request.prompt().getOptions();
        if (options instanceof ResponsesOptions responses) {
            section(text, "RESPONSES INPUT", pretty(responses.getInput()));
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

    // 모델 응답을 처리하는 메소드
    public String response(ChatResponse response) {
        StringBuilder text = new StringBuilder("LLM RESPONSE");
        if (response == null) {
            return text.append(" | empty=true").toString();
        }
        for (Generation result : response.getResults()) {
            section(text, "ASSISTANT", content(result.getOutput().getText()));
            if (result.getOutput().hasToolCalls()) {
                section(text, "TOOL CALLS", pretty(result.getOutput().getToolCalls()));
            }
        }
        section(text, "METADATA", pretty(response.getMetadata()));
        return text.toString();
    }

    // 객체를 한 줄 JSON으로 출력한다. 문자열의 줄바꿈은 이스케이프하며 기존 호출명은 유지한다.
    public String pretty(Object value) {
        try {
            return json.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsString(value);
        } catch (Exception ignored) {
            return "(unable to format log value)";
        }
    }

    private void section(StringBuilder text, String title, String value) {
        text.append(" | ").append(title).append('=').append(value);
    }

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
