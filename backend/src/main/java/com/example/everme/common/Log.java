package com.example.everme.common;

import java.util.Map;
import java.util.ArrayList;
import java.util.UUID;
import org.slf4j.MDC;
import java.util.List;
import java.util.Set;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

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

// 로그 포맷·요청 문맥·사용량 집계와 처리 시간을 한곳에서 관리한다.
@Component
@Slf4j
public final class Log {
    // 필드
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final AtomicLong CALLS = new AtomicLong();
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();
    private final ObjectMapper json;
    private final TokenCountEstimator tokenEstimator = new JTokkitTokenCountEstimator(EncodingType.O200K_BASE);

    // 생성자
    public Log(ObjectMapper json) {
        this.json = json;
    }

    // 측정 상태는 호출마다 새로 만들어 싱글턴 포매터에 요청별 상태가 섞이지 않도록 한다.
    public LlmTiming llmTiming(String stage, String model, String mode) {
        return new LlmTiming(stage, model, mode);
    }

    // 일반 업무 구간의 시작·단계·종료 시간을 측정한다.
    public static Timing timing(String operation) {
        return new Timing(operation);
    }

    // 요청 준비·첫 텍스트 조각·완료·결과 변환 시간을 같은 호출 ID로 기록한다.
    public final class LlmTiming implements AutoCloseable {
        private final String stage;
        private final String model;
        private final String mode;
        private final Log.Scope trace = Log.open();
        private final long callId = Log.nextCall();
        private boolean usageRecorded;
        private final String requestId;
        private final long start = System.nanoTime();
        private final AtomicLong last = new AtomicLong(start);
        private final AtomicBoolean firstChunk = new AtomicBoolean();
        private boolean successful;

        private LlmTiming(String stage, String model, String mode) {
            this.stage = stage;
            this.model = model;
            this.mode = mode;
            this.requestId = Log.requestNumber();
            write("start", 0, 0);
        }

        public void mark(String event) {
            long now = System.nanoTime();
            write(event, now - last.getAndSet(now), now - start);
        }

        // 요청 구성을 토큰으로 추정하며 프로토콜 오버헤드는 합산하지 않는다.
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
                        "llm event=input stage={} model={} mode={} req={} call={} tokenizer=o200k_base estimatedInputTokens={} systemTokens={} inputTextTokens={} schemaTokens={} toolTokens={} includesProtocolOverhead=false reasoningEffort={}",
                        stage, model, mode, requestId, callId, systemTokens + inputTokens + schemaTokens + toolTokens,
                        systemTokens, inputTokens, schemaTokens, toolTokens,
                        reasoningEffort == null || reasoningEffort.isBlank() ? "default" : reasoningEffort);
            } catch (RuntimeException failure) {
                log.info(
                        "llm event=input stage={} model={} mode={} req={} call={} estimatedInputTokens=unavailable",
                        stage, model, mode, requestId, callId);
            }
        }

        // 공급자가 반환한 실제 사용량을 기록하며 누락된 값을 추정치로 대체하지 않는다.
        public void usage(Usage usage) {
            if (!usageRecorded) { Log.usage(usage); usageRecorded = true; }
            if (!log.isInfoEnabled())
                return;
            try {
                if (usage == null || usage.getPromptTokens() == null || usage.getPromptTokens() <= 0) {
                    log.info("llm event=usage stage={} model={} mode={} req={} call={} usageAvailable=false",
                            stage, model, mode, requestId, callId);
                    return;
                }
                Object nativeUsage = JsonUtils.convert(json, usage.getNativeUsage());
                Object cached = JsonUtils.path(nativeUsage, "prompt_tokens_details", "cached_tokens");
                if (cached == null)
                    cached = JsonUtils.path(nativeUsage, "input_tokens_details", "cached_tokens");
                log.info(
                        "llm event=usage stage={} model={} mode={} req={} call={} usageAvailable=true actualInputTokens={} outputTokens={} cachedInputTokens={}",
                        stage, model, mode, requestId, callId, usage.getPromptTokens(), usage.getCompletionTokens(),
                        cached == null ? "unavailable" : cached);
            } catch (RuntimeException failure) {
                log.info("llm event=usage stage={} model={} mode={} req={} call={} usageAvailable=false",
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
            log.info("llm event={} stage={} model={} mode={} req={} call={} elapsedMs={} totalMs={}",
                    event, stage, model, mode, requestId, callId, elapsed / 1_000_000, total / 1_000_000);
        }

        @Override
        public void close() {
            if (!usageRecorded && !"embedding".equals(stage)) Log.usage(null);
            log.info("llm event=end stage={} model={} mode={} req={} call={} outcome={} totalMs={}",
                    stage, model, mode, requestId, callId, successful ? "success" : "failure",
                    (System.nanoTime() - start) / 1_000_000);
            trace.close();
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

    // 모델 응답을 처리하는 메소드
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

    // 프로토콜 연결 번호만 로그 사본에서 제거하고 업무 원문·출처 ID는 유지한다.
    private Object protocolView(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = JsonUtils.object();
            String type = JsonUtils.text(map.get("type"));
            boolean protocolItem = Set.of("function", "function_call", "function_call_output", "reasoning", "message").contains(type);
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = entry.getKey().toString();
                if (Set.of("call_id", "item_id", "response_id", "requestId", "callId").contains(key)) continue;
                if (protocolItem && "id".equals(key)) continue;
                copy.put(key, protocolView(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object item : list) copy.add(protocolView(item));
            return copy;
        }
        return value;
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


    // 요청 문맥과 비동기 전달은 정적 상태로 관리하고 포맷 의존성은 빈에 유지한다.
    public static Scope open() { return new Scope(); }
    public static long nextCall() { return CALLS.incrementAndGet(); }
    public static String requestNumber() { return MDC.get("logRequest"); }

    public static void usage(Usage usage) {
        State state = CURRENT.get();
        if (state == null) return;
        state.calls.incrementAndGet();
        if (usage == null || usage.getPromptTokens() == null || usage.getPromptTokens() <= 0) {
            state.missing.incrementAndGet();
            return;
        }
        state.input.addAndGet(usage.getPromptTokens());
        state.output.addAndGet(usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens());
        Object nativeUsage = usage.getNativeUsage();
        if (nativeUsage instanceof Map<?, ?> values) {
            Object details = values.get("input_tokens_details");
            if (details == null) details = values.get("prompt_tokens_details");
            if (details instanceof Map<?, ?> tokens && tokens.get("cached_tokens") instanceof Number cached)
                state.cached.addAndGet(cached.longValue());
        }
    }

    public static void firstText() {
        State state = CURRENT.get();
        if (state != null && state.first.compareAndSet(false, true))
            log.info("request event=first_text req={} elapsedMs={}", state.number, (System.nanoTime() - state.started) / 1_000_000);
    }

    public static Runnable wrap(Runnable task) {
        State captured = CURRENT.get();
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> {
            State previous = CURRENT.get();
            Map<String, String> previousContext = MDC.getCopyOfContextMap();
            try {
                if (captured == null) CURRENT.remove(); else CURRENT.set(captured);
                if (context == null) MDC.clear(); else MDC.setContextMap(context);
                task.run();
            } finally {
                if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
                if (previousContext == null) MDC.clear(); else MDC.setContextMap(previousContext);
            }
        };
    }

    public static <T> Consumer<T> wrapConsumer(Consumer<T> action) {
        State captured = CURRENT.get();
        Map<String, String> context = MDC.getCopyOfContextMap();
        return value -> {
            State previous = CURRENT.get();
            Map<String, String> previousContext = MDC.getCopyOfContextMap();
            try {
                if (captured == null) CURRENT.remove(); else CURRENT.set(captured);
                if (context == null) MDC.clear(); else MDC.setContextMap(context);
                action.accept(value);
            } finally {
                if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
                if (previousContext == null) MDC.clear(); else MDC.setContextMap(previousContext);
            }
        };
    }

    public static final class Scope implements AutoCloseable {
        private final boolean root = CURRENT.get() == null;
        private final String previous = MDC.get("logRequest");
        private Scope() {
            if (root) CURRENT.set(new State());
            MDC.put("logRequest", Long.toString(CURRENT.get().number));
        }
        public void close() {
            if (root) {
                State state = CURRENT.get();
                log.info("request event=usage req={} usageScope=generation modelCalls={} actualInputTokens={} outputTokens={} cachedInputTokens={} usageComplete={} missingUsageCalls={} totalMs={}",
                        state.number, state.calls.get(), state.input.get(), state.output.get(), state.cached.get(),
                        state.missing.get() == 0, state.missing.get(), (System.nanoTime() - state.started) / 1_000_000);
                CURRENT.remove();
            }
            if (previous == null) MDC.remove("logRequest"); else MDC.put("logRequest", previous);
        }
    }

    private static final class State {
        private final long number = REQUESTS.incrementAndGet();
        private final long started = System.nanoTime();
        private final AtomicLong calls = new AtomicLong(), input = new AtomicLong(), output = new AtomicLong();
        private final AtomicLong cached = new AtomicLong(), missing = new AtomicLong();
        private final AtomicBoolean first = new AtomicBoolean();
    }

    public static final class Timing implements AutoCloseable {

        // 필드
        private final String operation;
        private final Log.Scope trace;
        private final String requestId;
        private final String previousId;
        private final long start = System.nanoTime();
        private long last = start;
        private boolean successful;

        // 생성자
        private Timing(String operation) {
            this.operation = operation;
            trace = Log.open();
            previousId = MDC.get("requestId");
            requestId = previousId == null ? UUID.randomUUID().toString() : previousId;
            MDC.put("requestId", requestId);
            log.info(
                    "timing event=start operation={} req={}",
                    operation,
                    Log.requestNumber());
        }

        public void mark(String phase) {
            long now = System.nanoTime();
            log.info(
                    "timing event=phase operation={} req={} phase={} elapsedMs={} totalMs={}",
                    operation,
                    Log.requestNumber(),
                    phase,
                    (now - last) / 1_000_000,
                    (now - start) / 1_000_000);
            last = now;
        }

        public void success() {
            successful = true;
        }

        @Override
        public void close() {
            log.info(
                    "timing event=end operation={} req={} outcome={} totalMs={}",
                    operation,
                    Log.requestNumber(),
                    successful ? "success" : "failure",
                    (System.nanoTime() - start) / 1_000_000);
            trace.close();
            if (previousId == null) {
                MDC.remove("requestId");
            } else {
                MDC.put("requestId", previousId);
            }
        }

    }
}
