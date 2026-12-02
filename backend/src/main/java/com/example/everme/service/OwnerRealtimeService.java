package com.example.everme.service;

import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 브라우저 음성 전송을 연결한다. 답변 생성과 저장은 기존 사용자 대화 서비스가 담당한다.
@Service
@Profile("!clone-lab")
public class OwnerRealtimeService {
  private static final List<String> VOICES = List.of("alloy", "ash", "ballad", "coral", "echo",
      "sage", "shimmer", "verse", "marin", "cedar");
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private final ObjectMapper json;
  private final MemberDataService members;
  private final String apiBase;
  private final String apiKey;
  private final String model;
  private final String transcriptionModel;
  private final ConcurrentHashMap<UUID, Call> calls = new ConcurrentHashMap<>();

  private record Call(String email, String providerId) {}

  public OwnerRealtimeService(ObjectMapper json, MemberDataService members,
      @Value("${ai.api-base}") String apiBase,
      @Value("${spring.ai.openai.api-key}") String apiKey,
      @Value("${ai.realtime-model}") String model,
      @Value("${ai.transcription-model}") String transcriptionModel) {
    this.json = json;
    this.members = members;
    this.apiBase = apiBase.replaceAll("/+$", "");
    this.apiKey = apiKey;
    this.model = model;
    this.transcriptionModel = transcriptionModel;
  }

  // 인증된 사용자의 SDP만 중계하며 모델·목소리·자동 응답 정책은 서버에서 결정한다.
  public Map<String, String> connect(String email, String sdp) {
    if (sdp == null || sdp.length() > 65536 || !sdp.startsWith("v=0") || !sdp.contains("m=audio")) {
      throw ApiException.bad("올바른 음성 연결 정보가 필요합니다.");
    }
    String voice = members.voiceCode(email);
    if (!VOICES.contains(voice == null ? "" : voice)) voice = "marin";
    String boundary = "everme-" + UUID.randomUUID();
    try {
      String session = json.writeValueAsString(Map.of(
          "type", "realtime", "model", model, "output_modalities", List.of("audio"),
          "instructions", "서버가 제공한 답변을 한국어로 그대로 읽는 음성 인터페이스입니다. 독자적으로 답변을 생성하지 마세요.",
          "audio", Map.of("input", Map.of(
              "transcription", Map.of("model", transcriptionModel),
              "noise_reduction", Map.of("type", "near_field"),
              "turn_detection", Map.of("type", "server_vad", "threshold", 0.5,
                  "prefix_padding_ms", 300, "silence_duration_ms", 700,
                  "create_response", false, "interrupt_response", false)),
              "output", Map.of("voice", voice))));
      String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"sdp\"\r\n"
          + "Content-Type: application/sdp\r\n\r\n" + sdp
          + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"session\"\r\n"
          + "Content-Type: application/json\r\n\r\n" + session + "\r\n--" + boundary + "--\r\n";
      HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls"))
          .timeout(Duration.ofSeconds(45)).header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        throw ApiException.invalid("실시간 음성 연결을 시작하지 못했습니다. 잠시 후 다시 시도해 주세요.");
      }
      String location = response.headers().firstValue("Location").orElse("");
      String providerId = location.substring(location.lastIndexOf('/') + 1);
      if (!providerId.matches("[A-Za-z0-9_-]{1,200}") || !response.body().startsWith("v=0")) {
        throw ApiException.invalid("음성 연결 응답을 확인하지 못했습니다.");
      }
      UUID id = UUID.randomUUID();
      Call call = new Call(email, providerId);
      calls.put(id, call);
      // 탭 강제 종료 등으로 종료 요청이 유실돼도 서버의 연결 정보를 회수한다.
      CompletableFuture.delayedExecutor(15, TimeUnit.MINUTES).execute(() -> {
        if (calls.remove(id, call)) hangup(call);
      });
      return Map.of("id", id.toString(), "sdp", response.body());
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.invalid("음성 연결이 중단됐습니다.");
    } catch (IOException failure) {
      throw ApiException.invalid("음성 서버에 연결하지 못했습니다.");
    }
  }

  // 발급받은 사용자만 자신의 통화를 종료할 수 있다. 이미 종료된 요청도 성공 처리한다.
  public void disconnect(String email, UUID id) {
    Call call = calls.get(id);
    if (call == null || !call.email().equals(email)) return;
    if (calls.remove(id, call)) hangup(call);
  }

  private void hangup(Call call) {
    http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls/" + call.providerId() + "/hangup"))
        .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + apiKey)
        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
        .exceptionally(failure -> null);
  }
}
