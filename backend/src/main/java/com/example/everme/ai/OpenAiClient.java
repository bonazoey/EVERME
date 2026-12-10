package com.example.everme.ai;

import org.springframework.ai.chat.metadata.DefaultUsage;

import java.util.concurrent.CancellationException;

import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.core.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map.Entry;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;

import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.common.LogFormatter;
import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;

// 구조화 분석·대변인 답변·임베딩을 Spring AI 모델에 위임한다.
public class OpenAiClient implements Ai {
    // 필드
    private final ObjectMapper json;
    private final String key;
    private final String embedding;
    private final Map<String, String> models;
    private Map<String, String> efforts;
    private final AiTransport transport;
    private final ChatClient chatClient;
    private final ChatClient cloneChatClient;
    private final EmbeddingModel embeddingModel;
    private final Log formatter;

    // 단계별 모델 설정과 AI 호출에 사용할 클라이언트를 준비한다.
    public OpenAiClient(
            ObjectMapper json,
            @Value("${spring.ai.openai.api-key}") String key,
            @Value("${ai.generation-model}") String generation,
            @Value("${ai.analysis-model}") String analysis,
            @Value("${spring.ai.openai.chat.options.model}") String answer,
            @Value("${ai.embedding-model}") String embedding,
            @Value("${ai.generation-reasoning-effort:low}") String generationEffort,
            @Value("${ai.analysis-reasoning-effort:medium}") String analysisEffort,
            @Value("${ai.summary-reasoning-effort:medium}") String summaryEffort,
            @Value("${ai.answer-reasoning-effort:}") String answerEffort,
            AiTransport transport,
            @Qualifier("chatModel") ChatModel model,
            @Qualifier("responsesChatModel") ChatModel responseModel,
            @Qualifier("embeddingModel") EmbeddingModel embeddingModel,
            Log formatter, LogFormatter logFormatter) {
        configureEfforts(generationEffort, analysisEffort, summaryEffort, answerEffort);
        this.json = json;
        this.key = key;
        this.embedding = embedding;
        this.transport = transport;
        this.embeddingModel = embeddingModel;
        this.formatter = formatter;
        SimpleLoggerAdvisor logger = SimpleLoggerAdvisor.builder()
                .requestToString(logFormatter::request)
                .responseToString(logFormatter::response)
                .build();
        this.chatClient = ChatClient.builder(model).defaultAdvisors(logger).build();
        this.cloneChatClient = ChatClient.builder(responseModel).defaultAdvisors(logger).build();
        this.models = Map.of(
                "generation", generation, "summary", analysis, "analysis", analysis, "answer", answer);
    }

    // 단계별 추론 설정에서 공백을 없애고 허용된 값인지 확인한다.
    private void configureEfforts(String generation, String analysis, String summary, String answer) {
        efforts = Map.of(
                "generation",
                generation.strip(),
                "analysis",
                analysis.strip(),
                "summary",
                summary.strip(),
                "answer",
                answer.strip());
        for (String effort : efforts.values()) {
            if (!Set.of("", "none", "minimal", "low", "medium", "high", "xhigh", "max")
                    .contains(effort)) {
                throw new IllegalArgumentException("Invalid reasoning effort");
            }
        }
    }

    // 완료된 원본 응답에서 JSON 답변을 꺼내고 거절·잘못된 JSON은 오류로 알린다.
    public static Map<String, Object> parseStructuredOutput(ObjectMapper json, Map<String, Object> response) {
        if (!"completed".equals(JsonUtils.text(response.get("status")))) {
            throw ApiException.badGateway("모델이 결과 생성을 완료하지 못했습니다.");
        }
        for (Object item : JsonUtils.list(response.get("output"))) {
            for (Object content : JsonUtils.list(JsonUtils.path(item, "content"))) {
                if ("refusal".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
                    throw ApiException.badGateway("모델이 요청을 거절했습니다.");
                }
                if ("output_text".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
                    try {
                        Object parsed = parseJson(json, JsonUtils.text(JsonUtils.path(content, "text")));
                        if (!(parsed instanceof Map<?, ?>))
                            throw ApiException.badGateway("모델 JSON 결과가 객체가 아닙니다.");
                        return JsonUtils.map(parsed);
                    } catch (Exception e) {
                        throw ApiException.badGateway("모델 JSON 응답이 올바르지 않습니다.");
                    }
                }
            }
        }
        throw ApiException.badGateway("모델의 분석 결과가 없습니다.");
    }

    // 지정한 JSON 형식으로 결과를 받고 사용량과 처리 시간을 함께 돌려준다.
    @Override
    public Result structured(
            String stage, String instructions, Map<String, Object> input, Map<String, Object> schema) {
        return structured(stage, instructions, input, schema, models());
    }

    // 서버 설정이 바뀌어도 작업 등록 당시 저장한 모델과 추론 설정으로 결과를 받는다.
    @Override
    public Result structured(String stage, String instructions, Map<String, Object> input,
            Map<String, Object> schema, Map<String, Object> configuration) {
        String selectedModel = JsonUtils.text(configuration.get(stage));
        String selectedEffort = JsonUtils.text(JsonUtils.path(configuration, "reasoningEfforts", stage));
        if (selectedModel.isBlank())
            throw ApiException.badGateway("고정 모델 설정이 없습니다.");
        transport.beginRequestTracking();
        long start = System.nanoTime();
        try (Log.LlmTiming timing = formatter.llmTiming(stage, selectedModel, "structured")) {
            Map<String, Object> dynamic = JsonUtils.copy(input);
            String fixed = instructions;
            if (dynamic.containsKey("catalog")) {
                // 고정 카탈로그는 system 메시지 끝으로 옮겨 가변 입력과 분리한다.
                fixed += "\nCATALOG\n" + JsonUtils.write(json, dynamic.get("catalog"));
                dynamic.remove("catalog");
            }
            final String variable = JsonUtils.write(json, dynamic);
            String effort = selectedEffort;
            ResponseFormat format = responseFormat(schema);
            OpenAiChatOptions options = OpenAiChatOptions.builder()
                    .model(selectedModel)
                    .store(false)
                    .responseFormat(format)
                    .reasoningEffort(effort.isBlank() ? null : effort)
                    .build();
            timing.mark("prepared");
            timing.input(fixed, variable, schema, List.of(), effort);
            ChatResponse response = chatClient
                    .prompt()
                    .system(fixed)
                    .user(variable)
                    .options(options)
                    .call()
                    .chatResponse();
            timing.mark("complete");
            timing.usage(response == null ? null : response.getMetadata().getUsage());
            if (response == null
                    || response.getResult() == null
                    || !"STOP".equalsIgnoreCase(response.getResult().getMetadata().getFinishReason())) {
                throw ApiException.badGateway("모델 응답이 완료되지 않았습니다.");
            }
            Object parsed = parseJson(json, response.getResult().getOutput().getText());
            if (!JsonUtils.isMap(parsed)) {
                throw ApiException.badGateway("모델 JSON 결과가 없습니다.");
            }
            Map<String, Object> data = JsonUtils.map(parsed);
            timing.mark("parsed");
            Usage usage = response.getMetadata().getUsage();
            Object nativeUsage = JsonUtils.convert(json, usage.getNativeUsage());
            long cached = JsonUtils.longValue(JsonUtils.path(nativeUsage, "prompt_tokens_details", "cached_tokens"));
            timing.success();
            return new Result(
                    data,
                    selectedModel,
                    usage.getPromptTokens(),
                    usage.getCompletionTokens(),
                    (System.nanoTime() - start) / 1_000_000,
                    cached,
                    transport.retries());
        } catch (ApiException failure) {
            throw failure;
        } catch (Exception failure) {
            throw providerFailure(failure);
        } finally {
            transport.endRequestTracking();
        }
    }

    // 생성 중인 JSON 조각을 전달하고 완료 여부와 최종 JSON을 확인한다.
    @Override
    public Result streamStructured(String stage, String instructions, Map<String, Object> input,
            Map<String, Object> schema, Consumer<String> onChunk) {
        transport.beginRequestTracking();
        long start = System.nanoTime();
        try (Log.LlmTiming timing = formatter.llmTiming(stage, models.get(stage), "stream")) {
            String variable = JsonUtils.write(json, input);
            String effort = efforts.getOrDefault(stage, "");
            ResponseFormat format = responseFormat(schema);
            OpenAiChatOptions options = OpenAiChatOptions.builder().model(models.get(stage)).store(false)
                    .streamUsage(true)
                    .responseFormat(format).reasoningEffort(effort.isBlank() ? null : effort).build();
            StringBuilder raw = new StringBuilder();
            final ChatResponse[] last = { null };
            final Usage[] observedUsage = { null };
            final String[] observedFinish = { null };
            Consumer<String> contextualChunk = com.example.everme.common.Log.wrapConsumer(onChunk);
            timing.mark("prepared");
            timing.input(instructions, variable, schema, List.of(), effort);
            chatClient.prompt().system(instructions).user(variable).options(options)
                    .stream().chatResponse().doOnNext(chunk -> {
                        last[0] = chunk;
                        if (chunk.getResult() != null && chunk.getResult().getMetadata().getFinishReason() != null)
                            observedFinish[0] = chunk.getResult().getMetadata().getFinishReason();
                        if (chunk.getMetadata() != null && chunk.getMetadata().getUsage() != null
                                && chunk.getMetadata().getUsage().getPromptTokens() != null
                                && chunk.getMetadata().getUsage().getPromptTokens() > 0) {
                            observedUsage[0] = chunk.getMetadata().getUsage();
                        }
                        if (chunk.getResult() != null && chunk.getResult().getOutput().getText() != null) {
                            String text = chunk.getResult().getOutput().getText();
                            if (!text.isEmpty())
                                timing.firstChunk();
                            raw.append(text);
                            contextualChunk.accept(text);
                        }
                    }).blockLast();
            timing.mark("complete");
            timing.usage(observedUsage[0]);
            Object parsed = parseJson(json, raw.toString());
            if (!JsonUtils.isMap(parsed))
                throw ApiException.badGateway("모델 JSON 결과가 없습니다.");
            if (last[0] == null)
                throw ApiException.badGateway("모델 응답이 없습니다.");
            if (!"STOP".equalsIgnoreCase(observedFinish[0])) {
                throw ApiException.badGateway("모델 응답이 완료되지 않았습니다.");
            }
            timing.mark("parsed");
            Usage usage = observedUsage[0];
            Object nativeUsage = usage == null ? null : JsonUtils.convert(json, usage.getNativeUsage());
            timing.success();
            return new Result(JsonUtils.map(parsed), models.get(stage),
                    usage == null ? 0 : usage.getPromptTokens(),
                    usage == null ? 0 : usage.getCompletionTokens(),
                    (System.nanoTime() - start) / 1_000_000,
                    JsonUtils.longValue(JsonUtils.path(nativeUsage, "prompt_tokens_details", "cached_tokens")),
                    transport.retries());
        } catch (ApiException failure) {
            throw failure;
        } catch (Exception failure) {
            throw providerFailure(failure);
        } finally {
            transport.endRequestTracking();
        }
    }

    // 도구를 사용할 수 있는 요청을 보내고 원본 응답을 돌려준다.
    @Override
    public Map<String, Object> respond(
            String instructions,
            List<Object> input,
            Map<String, Object> schema,
            List<Map<String, Object>> tools) {
        transport.beginRequestTracking();
        try (Log.LlmTiming timing = formatter.llmTiming("answer", models.get("answer"), "tools")) {
            ResponsesOptions options = new ResponsesOptions(
                    models.get("answer"), efforts.getOrDefault("answer", ""), input, schema, tools);
            timing.mark("prepared");
            timing.input(instructions, JsonUtils.write(json, input), schema, tools, efforts.getOrDefault("answer", ""));
            ChatResponse response = cloneChatClient
                    .prompt()
                    .system(instructions)
                    .options(options)
                    .call()
                    .chatResponse();
            timing.mark("complete");
            timing.usage(response == null ? null : response.getMetadata().getUsage());
            if (response == null) {
                throw ApiException.badGateway("클론 응답이 없습니다.");
            }
            Object raw = response.getMetadata().get(ResponsesChatModel.RAW_RESPONSE);
            Map<String, Object> result = JsonUtils.map(raw);
            timing.mark("parsed");
            timing.success();
            return result;
        } catch (ApiException failure) {
            throw failure;
        } catch (Exception failure) {
            throw providerFailure(failure);
        } finally {
            transport.endRequestTracking();
        }
    }

    // 도구 사용 요청을 보내 답변 조각을 전달하고 완료된 원본 응답을 돌려준다.
    @Override
    public Map<String, Object> streamRespond(String instructions, List<Object> input,
            Map<String, Object> schema, List<Map<String, Object>> tools, Consumer<String> onChunk,
            BooleanSupplier cancelled) {
        transport.beginRequestTracking();
        try (Log.LlmTiming timing = formatter.llmTiming("answer", models.get("answer"), "tools_stream")) {
            String effort = efforts.getOrDefault("answer", "");
            Map<String, Object> body = new ResponsesOptions(models.get("answer"), effort, input, schema, tools)
                    .requestBody(instructions, true);
            timing.input(instructions, JsonUtils.write(json, input), schema, tools, effort);
            Map<String, Object> result = transport.stream("/responses", body, text -> {
                if (!text.isEmpty())
                    timing.firstChunk();
                onChunk.accept(text);
            }, cancelled);
            timing.mark("complete");
            Map<String, Object> usage = JsonUtils.map(result.get("usage"));
            timing.usage(usage.isEmpty() ? null
                    : new DefaultUsage(
                            JsonUtils.integer(usage.get("input_tokens")), JsonUtils.integer(usage.get("output_tokens")),
                            null, usage));
            timing.success();
            return result;
        } catch (CancellationException failure) {
            throw failure;
        } catch (ApiException failure) {
            throw failure;
        } catch (Exception failure) {
            throw providerFailure(failure);
        } finally {
            transport.endRequestTracking();
        }
    }

    // 문장을 벡터로 바꾸고 개수·차원·숫자가 올바른지 확인한다.
    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) {
            return List.of();
        }
        transport.beginRequestTracking();
        try (Log.LlmTiming timing = formatter.llmTiming("embedding", embedding, "embedding")) {
            List<float[]> vectors = embeddingModel.embed(texts);
            timing.mark("complete");
            if (vectors.size() != texts.size()) {
                throw ApiException.badGateway("임베딩 개수가 맞지 않습니다.");
            }
            for (float[] vector : vectors) {
                if (vector.length != 1536) {
                    throw ApiException.badGateway("임베딩 차원이 맞지 않습니다.");
                }
                for (float value : vector) {
                    if (!Float.isFinite(value)) {
                        throw ApiException.badGateway("잘못된 임베딩 값입니다.");
                    }
                }
            }
            timing.mark("validated");
            timing.success();
            return vectors;
        } catch (ApiException failure) {
            throw failure;
        } catch (Exception failure) {
            throw providerFailure(failure);
        } finally {
            transport.endRequestTracking();
        }
    }

    // 일반 호출과 스트리밍이 같은 JSON 응답 형식을 사용하도록 설정을 만든다.
    private ResponseFormat responseFormat(Map<String, Object> schema) {
        return ResponseFormat.builder().type(ResponseFormat.Type.JSON_SCHEMA)
                .jsonSchema(ResponseFormat.JsonSchema.builder().name("everme").strict(true)
                        .schema(JsonUtils.write(json, schema)).build())
                .build();
    }

    // JSON을 읽되 같은 키가 중복되면 오류로 처리한다.
    private static Object parseJson(ObjectMapper json, String text) throws java.io.IOException {
        return json.readerFor(Object.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readValue(text);
    }

    // 원인에 담긴 API 오류를 찾아 돌려주고, 없으면 공통 AI 오류로 바꾼다.
    private ApiException providerFailure(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException lab) {
                return lab;
            }
        }
        return new ApiException(502, "Spring AI 모델 요청 또는 응답 해석에 실패했습니다.");
    }

    // 현재 모델명, 추론 설정, API 키 설정 여부를 돌려준다.
    @Override
    public Map<String, Object> models() {
        Map<String, Object> result = JsonUtils.object();
        for (Entry<String, String> entry : models.entrySet()) {
            result.put(entry.getKey(), entry.getValue());
        }
        result.put("reasoningEfforts", new LinkedHashMap<String, Object>(efforts));
        result.put("embedding", embedding);
        result.put("keyConfigured", !key.isBlank());
        result.put("framework", "spring-ai");
        return result;
    }

}
