package com.example.everme.ai;

import com.fasterxml.jackson.core.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import com.example.everme.common.LogFormatter;
import com.example.everme.conf.AiConfiguration;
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
  private final LogFormatter formatter;

  // 생성자
  // Spring이 쓰는 유일한 생성자. 단계별 reasoning effort도 여기서 받아 configureEfforts로 검증한다.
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
      LogFormatter formatter) {
    configureEfforts(generationEffort, analysisEffort, summaryEffort, answerEffort);
    this.json = json;
    this.key = key;
    this.embedding = embedding;
    this.transport = transport;
    this.embeddingModel = embeddingModel;
    this.formatter = formatter;
    SimpleLoggerAdvisor logger =
        SimpleLoggerAdvisor.builder()
            .requestToString(formatter::request)
            .responseToString(formatter::response)
            .build();
    this.chatClient = ChatClient.builder(model).defaultAdvisors(logger).build();
    this.cloneChatClient = ChatClient.builder(responseModel).defaultAdvisors(logger).build();
    this.models =
        Map.of(
            "generation", generation, "summary", analysis, "analysis", analysis, "answer", answer);
  }

  // 테스트용 클라이언트를 만드는 메소드
  // 가짜 HTTP 서버 주소(base)로 Spring과 같은 모델 구성을 직접 만든다. effort는 설정 기본값을 쓴다.
  public static OpenAiClient standalone(
      ObjectMapper json,
      String key,
      String base,
      String generation,
      String analysis,
      String answer,
      String embedding) {
    AiTransport transport = new AiTransport(json, key, base);
    return new OpenAiClient(
        json,
        key,
        generation,
        analysis,
        answer,
        embedding,
        "low",
        "medium",
        "medium",
        "",
        transport,
        AiConfiguration.createChatModel(AiConfiguration.api(transport, key, base)),
        new ResponsesChatModel(json, transport),
        AiConfiguration.createEmbeddingModel(AiConfiguration.api(transport, key, base), embedding),
        new LogFormatter(json));
  }

  // 단계별 reasoning effort를 검증해 설정하는 메소드
  // 빈 문자열이면 reasoning 파라미터를 보내지 않는다. 테스트에서 값을 바꿀 때도 쓴다.
  void configureEfforts(String generation, String analysis, String summary, String answer) {
    efforts =
        Map.of(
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

  public static Map<String, Object> output(ObjectMapper json, Map<String, Object> response) {
    if (!"completed".equals(JsonUtils.text(response.get("status")))) {
      throw ApiException.invalid("모델이 결과 생성을 완료하지 못했습니다.");
    }
    for (Object item : JsonUtils.list(response.get("output"))) {
      for (Object content : JsonUtils.list(JsonUtils.path(item, "content"))) {
        if ("refusal".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
          throw ApiException.invalid("모델이 요청을 거절했습니다.");
        }
        if ("output_text".equals(JsonUtils.text(JsonUtils.path(content, "type")))) {
          try {
            return JsonUtils.map(
                json.readValue(JsonUtils.text(JsonUtils.path(content, "text")), Object.class));
          } catch (Exception e) {
            throw ApiException.invalid("모델 JSON 응답이 올바르지 않습니다.");
          }
        }
      }
    }
    throw ApiException.invalid("모델의 분석 결과가 없습니다.");
  }

  // JSON 형식으로 LLM을 호출하는 메소드
  @Override
  public Result structured(
      String stage, String instructions, Map<String, Object> input, Map<String, Object> schema) {
    transport.begin();
    long start = System.nanoTime();
    try (LogFormatter.LlmTiming timing = formatter.llmTiming(stage, models.get(stage), "structured")) {
      Map<String, Object> dynamic = JsonUtils.copy(input);
      String fixed = instructions;
      if (dynamic.containsKey("catalog")) {
        // 고정 카탈로그는 system 메시지 끝으로 옮겨 가변 입력과 분리한다.
        fixed += "\nCATALOG\n" + JsonUtils.write(json, dynamic.get("catalog"));
        dynamic.remove("catalog");
      }
      final String variable = JsonUtils.write(json, dynamic);
      final int fixedCharacters = fixed.length();
      String effort = efforts.getOrDefault(stage, "");
      ResponseFormat format =
          ResponseFormat.builder()
              .type(ResponseFormat.Type.JSON_SCHEMA)
              .jsonSchema(
                  ResponseFormat.JsonSchema.builder()
                      .name("clone_lab")
                      .strict(true)
                      .schema(JsonUtils.write(json, schema))
                      .build())
              .build();
      OpenAiChatOptions options =
          OpenAiChatOptions.builder()
              .model(models.get(stage))
              .store(false)
              .responseFormat(format)
              .reasoningEffort(effort.isBlank() ? null : effort)
              .build();
      timing.mark("prepared");
      timing.input(fixed, variable, schema, List.of(), effort);
      ChatResponse response =
          chatClient
              .prompt()
              .system(fixed)
              .user(variable)
              .options(options)
              .advisors(
                  advisor ->
                      advisor
                          .param("labStage", stage)
                          .param("fixedCharacters", fixedCharacters)
                          .param("variableCharacters", variable.length()))
              .call()
              .chatResponse();
      timing.mark("complete");
      timing.usage(response == null ? null : response.getMetadata().getUsage());
      if (response == null
          || response.getResult() == null
          || !"STOP".equalsIgnoreCase(response.getResult().getMetadata().getFinishReason())) {
        throw ApiException.invalid("모델 응답이 완료되지 않았습니다.");
      }
      Object parsed = json.readerFor(Object.class)
          .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .readValue(response.getResult().getOutput().getText());
      if (!JsonUtils.isMap(parsed)) {
        throw ApiException.invalid("모델 JSON 결과가 없습니다.");
      }
      Map<String, Object> data = JsonUtils.map(parsed);
      timing.mark("parsed");
      Usage usage = response.getMetadata().getUsage();
      Object nativeUsage = JsonUtils.convert(json, usage.getNativeUsage());
      long cached =
          JsonUtils.longValue(JsonUtils.path(nativeUsage, "prompt_tokens_details", "cached_tokens"));
      timing.success();
      return new Result(
          data,
          models.get(stage),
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
      transport.end();
    }
  }

  @Override
  public Result streamStructured(String stage, String instructions, Map<String, Object> input,
      Map<String, Object> schema, Consumer<String> onChunk) {
    transport.begin();
    long start = System.nanoTime();
    try (LogFormatter.LlmTiming timing = formatter.llmTiming(stage, models.get(stage), "stream")) {
      String variable = JsonUtils.write(json, input);
      String effort = efforts.getOrDefault(stage, "");
      ResponseFormat format = ResponseFormat.builder()
          .type(ResponseFormat.Type.JSON_SCHEMA)
          .jsonSchema(ResponseFormat.JsonSchema.builder().name("clone_lab").strict(true)
              .schema(JsonUtils.write(json, schema)).build())
          .build();
      OpenAiChatOptions options = OpenAiChatOptions.builder().model(models.get(stage)).store(false)
          .responseFormat(format).reasoningEffort(effort.isBlank() ? null : effort).build();
      StringBuilder raw = new StringBuilder();
      final ChatResponse[] last = {null};
      final Usage[] observedUsage = {null};
      timing.mark("prepared");
      timing.input(instructions, variable, schema, List.of(), effort);
      chatClient.prompt().system(instructions).user(variable).options(options)
          .advisors(advisor -> advisor.param("labStage", stage)
              .param("fixedCharacters", instructions.length())
              .param("variableCharacters", variable.length()))
          .stream().chatResponse().doOnNext(chunk -> {
            last[0] = chunk;
            if (chunk.getMetadata() != null && chunk.getMetadata().getUsage() != null) {
              observedUsage[0] = chunk.getMetadata().getUsage();
            }
            if (chunk.getResult() != null && chunk.getResult().getOutput().getText() != null) {
              String text = chunk.getResult().getOutput().getText();
              if (!text.isEmpty()) timing.firstChunk();
              raw.append(text);
              onChunk.accept(text);
            }
          }).blockLast();
      timing.mark("complete");
      timing.usage(observedUsage[0]);
      Object parsed = json.readerFor(Object.class)
          .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .readValue(raw.toString());
      if (!JsonUtils.isMap(parsed)) throw ApiException.invalid("모델 JSON 결과가 없습니다.");
      if (last[0] == null) throw ApiException.invalid("모델 응답이 없습니다.");
      String finishReason = last[0].getResult() == null ? null
          : last[0].getResult().getMetadata().getFinishReason();
      if (finishReason != null && !"STOP".equalsIgnoreCase(finishReason)) {
        throw ApiException.invalid("모델 응답이 완료되지 않았습니다.");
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
      transport.end();
    }
  }

  // 도구 호출을 포함한 클론 답변 메소드
  @Override
  public Map<String, Object> respond(
      String instructions,
      List<Object> input,
      Map<String, Object> schema,
      List<Map<String, Object>> tools) {
    transport.begin();
    try (LogFormatter.LlmTiming timing = formatter.llmTiming("answer", models.get("answer"), "tools")) {
      ResponsesOptions options =
          new ResponsesOptions(
              models.get("answer"), efforts.getOrDefault("answer", ""), input, schema, tools);
      timing.mark("prepared");
      timing.input(instructions, JsonUtils.write(json, input), schema, tools, efforts.getOrDefault("answer", ""));
      ChatResponse response =
          cloneChatClient
              .prompt()
              .system(instructions)
              .options(options)
              .advisors(advisor -> advisor.param("labStage", "answer"))
              .call()
              .chatResponse();
      timing.mark("complete");
      timing.usage(response == null ? null : response.getMetadata().getUsage());
      if (response == null) {
        throw ApiException.invalid("클론 응답이 없습니다.");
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
      transport.end();
    }
  }

  // 텍스트 임베딩을 생성하는 메소드
  @Override
  public List<float[]> embed(List<String> texts) {
    if (texts.isEmpty()) {
      return List.of();
    }
    transport.begin();
    try (LogFormatter.LlmTiming timing = formatter.llmTiming("embedding", embedding, "embedding")) {
      List<float[]> vectors = embeddingModel.embed(texts);
      timing.mark("complete");
      if (vectors.size() != texts.size()) {
        throw ApiException.invalid("임베딩 개수가 맞지 않습니다.");
      }
      for (float[] vector : vectors) {
        if (vector.length != 1536) {
          throw ApiException.invalid("임베딩 차원이 맞지 않습니다.");
        }
        for (float value : vector) {
          if (!Float.isFinite(value)) {
            throw ApiException.invalid("잘못된 임베딩 값입니다.");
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
      transport.end();
    }
  }

  private ApiException providerFailure(Exception failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ApiException lab) {
        return lab;
      }
    }
    return new ApiException(502, "Spring AI 모델 요청 또는 응답 해석에 실패했습니다.");
  }

  // 사용 중인 모델 설정을 반환하는 메소드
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

  // 모델 접근 권한을 확인하는 메소드
  public List<String> checkModels() {
    transport.begin();
    try {
      List<String> result = new ArrayList<String>();
      LinkedHashSet<String> names = new LinkedHashSet<>(models.values());
      names.add(embedding);
      for (String name : names) {
        transport.request("/models/" + name, null);
        result.add(name);
      }
      return result;
    } catch (ApiException failure) {
      throw failure;
    } catch (Exception failure) {
      throw providerFailure(failure);
    } finally {
      transport.end();
    }
  }

  static boolean retryableConnection(IOException failure) {
    return AiTransport.retryableConnection(failure);
  }

  static long retryAfter(String value) {
    return AiTransport.retryAfter(value);
  }
}
