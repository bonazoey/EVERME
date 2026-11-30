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
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;
import org.springframework.retry.support.RetryTemplate;

import com.example.everme.ai.AiTransport;
import com.example.everme.ai.OpenAiClient;
import com.example.everme.ai.ResponsesChatModel;
import com.fasterxml.jackson.databind.ObjectMapper;

// 일반 백엔드 AI 통신과 단계별 모델을 구성한다. Lab 설정은 별도 프로필로 유지한다.
@PropertySource("classpath:application-ai.properties")
@Configuration(proxyBeanMethods = false)
@Profile("!clone-lab")
public class AiConfiguration {
  // 일반 패키지의 AI 구현에 단계별 모델과 추론 강도를 전달한다.
  @Bean
  OpenAiClient aiClient(
      ObjectMapper json,
      Environment environment,
      AiTransport transport,
      @Qualifier("chatModel") OpenAiChatModel chatModel,
      @Qualifier("responsesChatModel") ResponsesChatModel responsesChatModel,
      @Qualifier("embeddingModel") OpenAiEmbeddingModel embeddingModel) {
    return new OpenAiClient(
        json,
        environment.getRequiredProperty("ai.api-key"),
        environment.getRequiredProperty("ai.generation-model"),
        environment.getRequiredProperty("ai.analysis-model"),
        environment.getRequiredProperty("ai.answer-model"),
        environment.getRequiredProperty("ai.embedding-model"),
        environment.getRequiredProperty("ai.generation-reasoning-effort"),
        environment.getRequiredProperty("ai.analysis-reasoning-effort"),
        environment.getRequiredProperty("ai.summary-reasoning-effort"),
        environment.getRequiredProperty("ai.answer-reasoning-effort"),
        transport, chatModel, responsesChatModel, embeddingModel);
  }
  // 재시도와 오류 원인 기록을 담당하는 HTTP 전송기를 등록한다.
  @Bean
  AiTransport aiTransport(
      ObjectMapper json,
      @Value("${ai.api-key}") String key,
      @Value("${ai.api-base}") String base) {
    return new AiTransport(json, key, base);
  }

  // Chat Completions와 임베딩 API에 공통 전송기를 연결한다.
  @Bean("openAiApi")
  OpenAiApi openAiApi(
      AiTransport transport,
      @Value("${ai.api-key}") String key,
      @Value("${ai.api-base}") String base) {
    return api(transport, key, base);
  }

  public static OpenAiApi api(AiTransport transport, String key, String base) {
    return OpenAiApi.builder()
        .apiKey(key.isBlank() ? "lab-not-configured" : key)
        .baseUrl(base.replaceAll("/+$", ""))
        .completionsPath("/chat/completions")
        .embeddingsPath("/embeddings")
        .restClientBuilder(transport.builder())
        .build();
  }

  // 분석과 요약에 사용할 채팅 모델을 등록한다.
  @Bean("chatModel")
  OpenAiChatModel chatModel(@Qualifier("openAiApi") OpenAiApi api) {
    return createChatModel(api);
  }

  public static OpenAiChatModel createChatModel(OpenAiApi api) {
    return OpenAiChatModel.builder()
        .openAiApi(api)
        .defaultOptions(OpenAiChatOptions.builder().temperature(null).store(false).build())
        .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
        .build();
  }

  // 벡터 저장소와 동일한 1536차원 임베딩 모델을 등록한다.
  @Bean("embeddingModel")
  OpenAiEmbeddingModel embeddingModel(
      @Qualifier("openAiApi") OpenAiApi api, @Value("${ai.embedding-model}") String model) {
    return createEmbeddingModel(api, model);
  }

  public static OpenAiEmbeddingModel createEmbeddingModel(OpenAiApi api, String model) {
    return new OpenAiEmbeddingModel(
        api,
        MetadataMode.NONE,
        OpenAiEmbeddingOptions.builder().model(model).dimensions(1536).build(),
        RetryTemplate.builder().maxAttempts(1).build());
  }

  // 대변인의 도구 호출에 사용할 Responses API 어댑터를 등록한다.
  @Bean("responsesChatModel")
  ResponsesChatModel responsesChatModel(ObjectMapper json, AiTransport transport) {
    return new ResponsesChatModel(json, transport);
  }
}
