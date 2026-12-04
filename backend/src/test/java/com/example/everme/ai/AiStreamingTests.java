package com.example.everme.ai;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import com.example.everme.common.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AiStreamingTests {
  private final ObjectMapper json = new ObjectMapper();
  private final AiTransport transport = new AiTransport(json, "test", "http://localhost");

  @Test
  void chatStreamingKeepsPositiveUsageAndFinishReasonAcrossEmptyFinalChunk() {
    org.springframework.ai.chat.model.ChatModel model = org.mockito.Mockito.mock(org.springframework.ai.chat.model.ChatModel.class);
    org.springframework.ai.chat.model.ChatResponse text = new org.springframework.ai.chat.model.ChatResponse(List.of(
        new org.springframework.ai.chat.model.Generation(org.springframework.ai.chat.messages.AssistantMessage.builder()
            .content("{\"assistant\":\"사과\"}").build(),
            org.springframework.ai.chat.metadata.ChatGenerationMetadata.builder().finishReason("STOP").build())));
    org.springframework.ai.chat.model.ChatResponse usage = new org.springframework.ai.chat.model.ChatResponse(List.of(),
        org.springframework.ai.chat.metadata.ChatResponseMetadata.builder()
            .usage(new org.springframework.ai.chat.metadata.DefaultUsage(20, 3, 23)).build());
    org.springframework.ai.chat.model.ChatResponse empty = new org.springframework.ai.chat.model.ChatResponse(List.of());
    org.mockito.Mockito.when(model.stream(org.mockito.ArgumentMatchers.any(org.springframework.ai.chat.prompt.Prompt.class)))
        .thenReturn(reactor.core.publisher.Flux.just(text, usage, empty));
    OpenAiClient client = new OpenAiClient(json, "test", "generation", "analysis", "answer", "embedding", "", "", "", "",
        transport, model, model, org.mockito.Mockito.mock(org.springframework.ai.embedding.EmbeddingModel.class),
        new com.example.everme.common.Log(json));
    Ai.Result result = client.streamStructured("answer", "규칙", Map.of(), new AiSchemas().object(Map.of("assistant", new AiSchemas().string())), ignored -> {});
    assertEquals(20, result.inputTokens());
    assertEquals(3, result.outputTokens());
    org.mockito.ArgumentCaptor<org.springframework.ai.chat.prompt.Prompt> prompt = org.mockito.ArgumentCaptor.forClass(org.springframework.ai.chat.prompt.Prompt.class);
    org.mockito.Mockito.verify(model).stream(prompt.capture());
    assertEquals(Boolean.TRUE, ((org.springframework.ai.openai.OpenAiChatOptions) prompt.getValue().getOptions()).getStreamUsage());
  }

  @Test
  void handlesByteFragmentationUnicodeMultilineDataAndCompletedUsage() throws Exception {
    String events = ": heartbeat\n\ndata: {\"type\":\"response.output_text.delta\",\n" +
        "data: \"delta\":\"사과\"}\n\n" + event(Map.of("type", "response.completed", "response",
            Map.of("status", "completed", "output", List.of(), "usage", Map.of("input_tokens", 20, "output_tokens", 3))));
    InputStream bytes = new ByteArrayInputStream(events.getBytes(StandardCharsets.UTF_8)) {
      @Override public synchronized int read(byte[] buffer, int off, int len) { return super.read(buffer, off, Math.min(len, 1)); }
    };
    StringBuilder text = new StringBuilder();
    Map<String, Object> result = transport.readEvents(bytes, text::append, () -> false);
    assertEquals("사과", text.toString());
    assertEquals(20, JsonUtils.path(result, "usage", "input_tokens"));
  }

  @Test
  void partialToolArgumentsAreNotExecutedAndFinalArgumentsArePreserved() throws Exception {
    Map<String, Object> call = Map.of("type", "function_call", "name", "readConversation", "call_id", "keep",
        "arguments", "{\"messageId\":\"929\"}");
    String events = event(Map.of("type", "response.function_call_arguments.delta", "delta", "{\"messageId\":"))
        + event(Map.of("type", "response.completed", "response", Map.of("status", "completed", "output", List.of(call))));
    AtomicInteger text = new AtomicInteger();
    Map<String, Object> result = transport.readEvents(bytes(events), delta -> text.incrementAndGet(), () -> false);
    assertEquals(0, text.get());
    assertEquals(call, JsonUtils.list(result.get("output")).getFirst());
  }

  @Test
  void failsOnIncompleteStreamErrorAndCancellation() {
    for (String events : List.of("", event(Map.of("type", "response.failed")), event(Map.of("type", "response.incomplete")),
        event(Map.of("type", "error")), "data: {bad}\n\n"))
      assertThrows(Exception.class, () -> transport.readEvents(bytes(events), ignored -> {}, () -> false));
    assertThrows(java.util.concurrent.CancellationException.class,
        () -> transport.readEvents(bytes("data: {}\n\n"), ignored -> {}, () -> true));
  }

  @Test
  void brokenStreamIsNotAutomaticallyRetried() throws Exception {
    com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0);
    AtomicInteger requests = new AtomicInteger();
    server.createContext("/responses", exchange -> {
      requests.incrementAndGet();
      exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
      exchange.sendResponseHeaders(200, 0);
      exchange.getResponseBody().write(event(Map.of("type", "response.output_text.delta", "delta", "partial")).getBytes(StandardCharsets.UTF_8));
      exchange.close();
    });
    server.start();
    try {
      AiTransport live = new AiTransport(json, "test", "http://localhost:" + server.getAddress().getPort());
      assertThrows(RuntimeException.class, () -> live.stream("/responses", Map.of(), ignored -> {}, () -> false));
      assertEquals(1, requests.get());
    } finally { server.stop(0); }
  }

  private String event(Object event) { return "data: " + JsonUtils.write(json, event) + "\n\n"; }
  private InputStream bytes(String events) { return new ByteArrayInputStream(events.getBytes(StandardCharsets.UTF_8)); }
}
