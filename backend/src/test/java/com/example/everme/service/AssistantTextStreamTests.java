package com.example.everme.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AssistantTextStreamTests {
  @Test
  void emitsOnlyDecodedAssistantTextAcrossJsonChunkBoundaries() {
    StringBuilder displayed = new StringBuilder();
    AssistantTextStream stream = new AssistantTextStream(new ObjectMapper(), displayed::append);
    stream.accept("{\"assistant\":\"안녕\\");
    assertEquals("안녕", displayed.toString());
    stream.accept("n반가워\\u0021\",\"userMessageClassification\":{\"level\":\"L1\"}}");
    assertEquals("안녕\n반가워!", displayed.toString());
  }

  @Test
  void waitsForAssistantFieldWhenClassificationArrivesFirst() {
    StringBuilder displayed = new StringBuilder();
    AssistantTextStream stream = new AssistantTextStream(new ObjectMapper(), displayed::append);
    stream.accept("{\"userMessageClassification\":{\"level\":\"L1\"},\"assi");
    assertEquals("", displayed.toString());
    stream.accept("stant\":\"답변\"}");
    assertEquals("답변", displayed.toString());
  }
}
