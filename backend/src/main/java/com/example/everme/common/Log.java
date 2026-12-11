package com.example.everme.common;

import java.util.function.Consumer;

import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import java.util.List;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.ai.chat.metadata.Usage;

import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.knuddels.jtokkit.api.EncodingType;

import lombok.extern.slf4j.Slf4j;

// 요청 문맥·사용량 집계·처리 시간을 관리한다. 로그 문자열 구성은 LogFormatter가 맡는다.
@Component
@Slf4j
public final class Log {
    // 검색어·문맥 원문을 노출하지 않고 요청 사이의 입력 일치 여부를 비교한다.
    public static String fingerprint(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    // 일반 답변에 전달한 문맥의 존재와 변경 여부만 기록한다.
    public static void conversationContext(String mode, Long sessionId, Map<String, Object> context) {
        for (String field : List.of("recent", "summaries")) {
            List<Object> sources = JsonUtils.list(context.get(field));
            log.info("answer_context req={} mode={} sessionId={} field={} count={} sources={}", requestNumber(),
                    mode, sessionId, field, sources.size(), sources.stream().map(source -> Map.of(
                            "id", JsonUtils.text(JsonUtils.path(source, "id")),
                            "hash", fingerprint(JsonUtils.text(JsonUtils.path(source,
                                    "recent".equals(field) ? "content" : "summary"))))).toList());
        }
    }
    // 필드
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final AtomicLong CALLS = new AtomicLong();
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();
    private final ObjectMapper json;
    private final LogFormatter formatter;
    private final TokenCountEstimator tokenEstimator = new JTokkitTokenCountEstimator(EncodingType.O200K_BASE);

    // 사용량을 읽을 JSON 도구와 로그 출력 도구를 보관한다.
    public Log(ObjectMapper json, LogFormatter formatter) {
        this.formatter = formatter;
        this.json = json;
    }

    // AI 호출 하나의 단계별 시간과 사용량을 기록할 측정 객체를 만든다.
    public LlmTiming llmTiming(String stage, String model, String mode) {
        return new LlmTiming(stage, model, mode);
    }

    // 일반 작업의 단계별 시간을 기록할 측정 객체를 만든다.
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

        // AI 호출의 식별 번호와 시작 시각을 준비하고 시작 로그를 남긴다.
        private LlmTiming(String stage, String model, String mode) {
            this.stage = stage;
            this.model = model;
            this.mode = mode;
            this.requestId = Log.requestNumber();
            write("start", 0, 0);
        }

        // 현재 단계까지 걸린 시간과 전체 경과 시간을 기록한다.
        public void mark(String event) {
            long now = System.nanoTime();
            write(event, now - last.getAndSet(now), now - start);
        }

        // 요청의 지침·입력·응답 형식·도구에 필요한 토큰 수를 추정해 기록한다. 통신 형식의 추가 비용은 제외한다.
        public void input(String system, String input, Map<String, Object> schema,
                List<Map<String, Object>> tools, String reasoningEffort) {
            if (!log.isInfoEnabled())
                return;
            try {
                long systemTokens = tokenEstimator.estimate(system);
                long inputTokens = tokenEstimator.estimate(input);
                long schemaTokens = schema == null || schema.isEmpty() ? 0 : tokenEstimator.estimate(formatter.pretty(schema));
                long toolTokens = tools == null || tools.isEmpty() ? 0 : tokenEstimator.estimate(formatter.pretty(tools));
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

        // 모델이 알려준 실제 토큰 사용량을 집계한다. 없는 값은 추정해서 채우지 않는다.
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

        // 첫 번째 텍스트 조각이 도착한 시간만 한 번 기록한다.
        public void firstChunk() {
            if (firstChunk.compareAndSet(false, true)) {
                long elapsed = System.nanoTime() - start;
                write("first_chunk", elapsed, elapsed);
            }
        }

        // 작업이 정상 완료됐다고 표시한다.
        public void success() {
            successful = true;
        }

        // AI 호출의 단계 이름과 경과 시간을 같은 호출 번호로 기록한다.
        private void write(String event, long elapsed, long total) {
            log.info("llm event={} stage={} model={} mode={} req={} call={} elapsedMs={} totalMs={}",
                    event, stage, model, mode, requestId, callId, elapsed / 1_000_000, total / 1_000_000);
        }

        // 종료 로그를 남기고 이 구간에서 사용한 요청 추적 상태를 정리하거나 이전 상태로 복구한다.
        @Override
        public void close() {
            if (!usageRecorded && !"embedding".equals(stage)) Log.usage(null);
            log.info("llm event=end stage={} model={} mode={} req={} call={} outcome={} totalMs={}",
                    stage, model, mode, requestId, callId, successful ? "success" : "failure",
                    (System.nanoTime() - start) / 1_000_000);
            trace.close();
        }
    }

    // 현재 요청의 로그 추적 구간을 연다. 중첩 호출은 기존 집계를 함께 쓴다.
    public static Scope open() { return new Scope(); }
    // AI 호출을 구분할 새 번호를 만든다.
    private static long nextCall() { return CALLS.incrementAndGet(); }
    // 현재 스레드의 로그 문맥에서 요청 번호를 읽는다.
    public static String requestNumber() { return MDC.get("logRequest"); }

    // 모델이 알려준 실제 토큰 사용량을 집계한다. 없는 값은 추정해서 채우지 않는다.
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

    // 요청의 첫 답변 텍스트가 나올 때까지 걸린 시간을 한 번 기록한다.
    public static void firstText() {
        State state = CURRENT.get();
        if (state != null && state.first.compareAndSet(false, true))
            log.info("request event=first_text req={} elapsedMs={}", state.number, (System.nanoTime() - state.started) / 1_000_000);
    }

    // 다른 스레드에서도 현재 요청의 로그 문맥을 쓰고 작업 후 기존 문맥으로 복구하도록 감싼다.
    public static Runnable wrap(Runnable task) {
        State captured = CURRENT.get();
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> runWithContext(captured, context, task);
    }

    // 콜백이 현재 요청의 로그 문맥을 쓰고 실행 후 기존 문맥으로 복구하도록 감싼다.
    public static <T> Consumer<T> wrapConsumer(Consumer<T> action) {
        State captured = CURRENT.get();
        Map<String, String> context = MDC.getCopyOfContextMap();
        return value -> runWithContext(captured, context, () -> action.accept(value));
    }

    // 전달받은 요청 문맥으로 실행하고, 실패해도 원래 스레드 문맥을 복구한다.
    private static void runWithContext(State captured, Map<String, String> context, Runnable task) {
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
    }

    public static final class Scope implements AutoCloseable {
        private final boolean root = CURRENT.get() == null;
        private final String previous = MDC.get("logRequest");
        // 기존 추적 상태가 없으면 요청 집계를 만들고 로그에 요청 번호를 연결한다.
        private Scope() {
            if (root) CURRENT.set(new State());
            MDC.put("logRequest", Long.toString(CURRENT.get().number));
        }
        // 종료 로그를 남기고 이 구간에서 사용한 요청 추적 상태를 정리하거나 이전 상태로 복구한다.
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

        // 작업 시작 시간을 기록하고 기존 요청 ID를 이어받거나 새 ID를 만든다.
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

        // 현재 단계까지 걸린 시간과 전체 경과 시간을 기록한다.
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

        // 작업이 정상 완료됐다고 표시한다.
        public void success() {
            successful = true;
        }

        // 종료 로그를 남기고 이 구간에서 사용한 요청 추적 상태를 정리하거나 이전 상태로 복구한다.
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
