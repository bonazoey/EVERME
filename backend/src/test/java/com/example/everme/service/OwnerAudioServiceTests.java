package com.example.everme.service;

import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnerAudioServiceTests {
  @Test
  void transcriptionSendsAudioWithFormatAndReadsReturnedText() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicReference<String> body = new AtomicReference<>();
    server.createContext("/v1/audio/transcriptions", exchange -> {
      body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      byte[] response = "{\"text\":\"오늘 산책했어\"}".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, response.length);
      try (var output = exchange.getResponseBody()) { output.write(response); }
    });
    server.start();
    try {
      OwnerAudioService service = new OwnerAudioService(new ObjectMapper(), mock(MemberDataService.class),
          "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "test", "realtime-test", "gpt-transcribe");
      MockMultipartFile file = new MockMultipartFile("file", "voice.webm", "audio/webm", new byte[] {1, 2, 3});
      assertEquals("오늘 산책했어", service.recognize(file));
      assertTrue(body.get().contains("filename=\"recording.webm\""));
      assertTrue(body.get().contains("gpt-transcribe"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void transcriptionRejectsEmptyAndUnsupportedFilesBeforeApiCall() {
    OwnerAudioService service = new OwnerAudioService(new ObjectMapper(), mock(MemberDataService.class),
        "http://localhost:1/v1", "test", "realtime-test", "gpt-transcribe");
    assertEquals(400, assertThrows(ApiException.class, () -> service.recognize(
        new MockMultipartFile("file", "empty.webm", "audio/webm", new byte[0]))).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.recognize(
        new MockMultipartFile("file", "note.txt", "text/plain", new byte[] {1}))).status());
  }
}
