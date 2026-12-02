package com.example.everme.service;

import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnerRealtimeServiceTests {
  @Test
  void connectsWithServerPolicyAndOnlyOwnerCanHangUp() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicReference<String> body = new AtomicReference<>();
    AtomicReference<String> authorization = new AtomicReference<>();
    CountDownLatch hungUp = new CountDownLatch(1);
    server.createContext("/v1/realtime/calls", exchange -> {
      if (exchange.getRequestURI().getPath().endsWith("/hangup")) {
        hungUp.countDown();
        exchange.sendResponseHeaders(200, -1);
        exchange.close();
        return;
      }
      authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
      body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      exchange.getResponseHeaders().add("Location", "/v1/realtime/calls/rtc_test");
      byte[] answer = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n".getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(201, answer.length);
      try (var output = exchange.getResponseBody()) { output.write(answer); }
    });
    server.start();
    try {
      MemberDataService members = mock(MemberDataService.class);
      when(members.voiceCode("owner@example.com")).thenReturn("cedar");
      OwnerRealtimeService service = new OwnerRealtimeService(new ObjectMapper(), members,
          "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "server-secret", "realtime-test", "transcribe-test");
      var result = service.connect("owner@example.com", "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n");
      assertEquals("Bearer server-secret", authorization.get());
      assertTrue(body.get().contains("\"create_response\":false"));
      assertTrue(body.get().contains("\"interrupt_response\":false"));
      assertTrue(body.get().contains("\"voice\":\"cedar\""));
      assertTrue(body.get().contains("transcribe-test"));
      assertTrue(result.get("sdp").startsWith("v=0"));
      assertFalse(result.toString().contains("server-secret"));
      UUID id = UUID.fromString(result.get("id"));
      service.disconnect("other@example.com", id);
      assertFalse(hungUp.await(150, TimeUnit.MILLISECONDS));
      service.disconnect("owner@example.com", id);
      assertTrue(hungUp.await(3, TimeUnit.SECONDS));
      service.disconnect("owner@example.com", id);
    } finally { server.stop(0); }
  }

  @Test
  void rejectsInvalidOrOversizedSdpBeforeReadingUserData() {
    MemberDataService members = mock(MemberDataService.class);
    OwnerRealtimeService service = new OwnerRealtimeService(new ObjectMapper(), members,
        "http://localhost:1/v1", "test", "test", "test");
    for (String sdp : new String[] { "", "not sdp", "v=0\nm=audio" + "x".repeat(65536) }) {
      assertEquals(400, assertThrows(ApiException.class, () -> service.connect("owner", sdp)).status());
    }
    verifyNoInteractions(members);
  }
}
