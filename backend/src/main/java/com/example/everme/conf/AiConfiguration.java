package com.example.everme.conf;

import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.retry.support.RetryTemplate;

import com.example.everme.ai.AiTransport;
import com.example.everme.ai.OpenAiClient;
import com.example.everme.ai.ResponsesChatModel;
import com.example.everme.common.Log;
import com.example.everme.common.LogFormatter;
import com.fasterxml.jackson.databind.ObjectMapper;

// AI 통신과 생성·분석·답변 단계별 모델을 구성한다.
@Configuration(proxyBeanMethods = false)
public class AiConfiguration {
  // 분석·요약·답변에 사용할 모델과 추론 설정을 모아 AI 클라이언트를 등록한다.
  @Bean
  OpenAiClient aiClient(
      ObjectMapper json,
      Environment environment,
      AiTransport transport,
      @Qualifier("chatModel") OpenAiChatModel chatModel,
      @Qualifier("responsesChatModel") ResponsesChatModel responsesChatModel,
      @Qualifier("embeddingModel") OpenAiEmbeddingModel embeddingModel,
      Log logFormatter, LogFormatter logFormat) {
    return new OpenAiClient(
        json,
        environment.getRequiredProperty("spring.ai.openai.api-key"),
        environment.getRequiredProperty("ai.generation-model"),
        environment.getRequiredProperty("ai.analysis-model"),
        environment.getRequiredProperty("spring.ai.openai.chat.options.model"),
        environment.getRequiredProperty("ai.embedding-model"),
        environment.getRequiredProperty("ai.generation-reasoning-effort"),
        environment.getRequiredProperty("ai.analysis-reasoning-effort"),
        environment.getRequiredProperty("ai.summary-reasoning-effort"),
        environment.getRequiredProperty("ai.answer-reasoning-effort"),
        transport, chatModel, responsesChatModel, embeddingModel, logFormatter, logFormat);
  }
  // 인증 키와 API 주소로 HTTP 통신·오류 기록·재시도 처리 객체를 등록한다.
  @Bean
  AiTransport aiTransport(
      ObjectMapper json,
      @Value("${spring.ai.openai.api-key}") String key,
      @Value("${ai.api-base}") String base) {
    return new AiTransport(json, key, base);
  }

  // 채팅과 임베딩 요청이 공통 HTTP 처리 객체를 사용하도록 연결한다.
  @Bean("openAiApi")
  OpenAiApi openAiApi(
      AiTransport transport,
      @Value("${spring.ai.openai.api-key}") String key,
      @Value("${ai.api-base}") String base) {
    return api(transport, key, base);
  }

  // API 주소를 정리하고 채팅·임베딩 경로와 인증 정보를 설정한다.
  public static OpenAiApi api(AiTransport transport, String key, String base) {
    return OpenAiApi.builder()
        .apiKey(key.isBlank() ? "api-key-not-configured" : key)
        .baseUrl(base.replaceAll("/+$", ""))
        .completionsPath("/chat/completions")
        .embeddingsPath("/embeddings")
        .restClientBuilder(transport.createRestClientBuilder())
        .build();
  }

  // 분석·요약에 사용할 채팅 모델을 등록한다.
  @Bean("chatModel")
  OpenAiChatModel chatModel(@Qualifier("openAiApi") OpenAiApi api) {
    return createChatModel(api);
  }

  // 채팅 모델을 만든다. 재시도는 HTTP 처리 객체가 맡도록 여기서는 한 번만 요청한다.
  public static OpenAiChatModel createChatModel(OpenAiApi api) {
    return OpenAiChatModel.builder()
        .openAiApi(api)
        .defaultOptions(OpenAiChatOptions.builder().temperature(null).reasoningEffort("low").store(false).build())
        .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
        .build();
  }

  // 벡터 저장소에 맞는 임베딩 모델을 등록한다.
  @Bean("embeddingModel")
  OpenAiEmbeddingModel embeddingModel(
      @Qualifier("openAiApi") OpenAiApi api, @Value("${ai.embedding-model}") String model) {
    return createEmbeddingModel(api, model);
  }

  // 1536차원 임베딩 모델을 만든다. 여기서는 별도 재시도를 하지 않는다.
  public static OpenAiEmbeddingModel createEmbeddingModel(OpenAiApi api, String model) {
    return new OpenAiEmbeddingModel(
        api,
        MetadataMode.NONE,
        OpenAiEmbeddingOptions.builder().model(model).dimensions(1536).build(),
        RetryTemplate.builder().maxAttempts(1).build());
  }

  // 도구 호출과 원본 응답을 보존하는 Responses 모델을 등록한다.
  @Bean("responsesChatModel")
  ResponsesChatModel responsesChatModel(AiTransport transport) {
    return new ResponsesChatModel(transport);
  }
}
