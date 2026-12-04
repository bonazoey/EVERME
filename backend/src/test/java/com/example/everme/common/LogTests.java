package com.example.everme.common;

import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class LogTests {
  @Test
  void nestedAndAsyncScopesShareNumberAndRestoreMdc() throws Exception {
    MDC.put("unrelated", "keep");
    try (Log.Scope root = Log.open()) {
      String number = Log.requestNumber();
      assertTrue(number.matches("[0-9]+"));
      try (Log.Timing nested = Log.timing("nested")) { assertEquals(number, Log.requestNumber()); }
      assertEquals(number, Log.requestNumber());
      try (var pool = Executors.newSingleThreadExecutor()) {
        pool.submit(Log.wrap(() -> {
          assertEquals(number, Log.requestNumber());
          try (Log.Scope child = Log.open()) { assertEquals(number, Log.requestNumber()); }
        })).get();
        assertNull(pool.submit(Log::requestNumber).get());
      }
    } finally {
      assertNull(Log.requestNumber());
      assertEquals("keep", MDC.get("unrelated"));
      MDC.remove("unrelated");
    }
  }

  @Test
  void simultaneousRequestsHaveDifferentNumbers() throws Exception {
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<java.util.concurrent.Future<String>> futures = new java.util.ArrayList<>();
      for (int i = 0; i < 50; i++) futures.add(pool.submit(() -> {
        try (Log.Scope scope = Log.open()) { return Log.requestNumber(); }
      }));
      HashSet<String> numbers = new HashSet<>();
      for (var future : futures) numbers.add(future.get());
      assertEquals(50, numbers.size());
    }
  }

  @Test
  void usageSummaryMarksMissingCallsInsteadOfReportingCompleteTotal() {
    Logger logger = (Logger) LoggerFactory.getLogger(Log.class);
    ListAppender<ILoggingEvent> capture = new ListAppender<>();
    capture.start(); logger.addAppender(capture);
    try {
      try (Log.Scope scope = Log.open()) {
        Log.usage(new DefaultUsage(30, 5, null, Map.of("input_tokens_details", Map.of("cached_tokens", 12))));
        Log.usage(null);
      }
      String summary = capture.list.getLast().getFormattedMessage();
      assertTrue(summary.contains("actualInputTokens=30"));
      assertTrue(summary.contains("cachedInputTokens=12"));
      assertTrue(summary.contains("usageComplete=false"));
      assertTrue(summary.contains("missingUsageCalls=1"));
    } finally { logger.detachAppender(capture); capture.stop(); }
  }

  @Test
  void formatterOmitsProtocolIdsAndKeepsBusinessIdsWithoutMutatingResponse() {
    Log formatter = new Log(new ObjectMapper());
    AssistantMessage.ToolCall tool = new AssistantMessage.ToolCall("call_secret", "function", "readConversation", "{\"messageId\":\"929\"}");
    ChatResponse response = new ChatResponse(List.of(new Generation(AssistantMessage.builder()
        .content("{\"messageId\":\"929\"}").toolCalls(List.of(tool)).build())),
        ChatResponseMetadata.builder().id("resp_secret").model("test").build());
    String text = formatter.response(response);
    assertFalse(text.contains("call_secret"));
    assertFalse(text.contains("resp_secret"));
    assertTrue(text.contains("929"));
    assertEquals("resp_secret", response.getMetadata().getId());
    assertEquals("call_secret", response.getResult().getOutput().getToolCalls().getFirst().id());
  }
}
