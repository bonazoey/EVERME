package com.example.everme.conversation.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.example.everme.common.Log;
import com.example.everme.conversation.prompt.OwnerPrompts;
import com.example.everme.conversation.support.VoiceInputCall;
import com.example.everme.conversation.support.SpeechText;
import com.example.everme.exception.ApiException;
import com.example.everme.member.service.EvermeSettingsService;
import com.fasterxml.jackson.databind.ObjectMapper;

// 실시간 마이크 연결(전사는 Realtime 세션에서 수행)과 저장된 AI 답변의 음성 생성(TTS 모델)·재생 준비를 관리한다.
@Service
public class VoiceService {
  // 상수
  private static final Logger log = LoggerFactory.getLogger(VoiceService.class);
  // 지원하는 Realtime 목소리 코드
  // 목소리를 추가하면 MemberController.updateSettings의 @Pattern과 everme_settings의 CHECK 제약(everme-settings-defaults.sql)도 함께 바꾼다.
  private static final List<String> VOICES = List.of(
      "alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse", "marin", "cedar");
  // 모든 목소리에 같은 미리듣기 인사말을 쓴다.
  private static final String VOICE_PREVIEW_TEXT = "안녕하세요. 이 목소리로 이야기할게요.";
  // 스트리밍 TTS 조각 크기(24kHz·16bit 기준). 첫 조각은 0.1초로 빨리 보내고 이후는 0.2초씩 모은다.
  private static final int FIRST_CHUNK_BYTES = 4800;
  private static final int NEXT_CHUNK_BYTES = 9600;

  // 필드
  private final ObjectMapper json;
  private final EvermeSettingsService evermeSettingsService;
  // OpenAI API 주소·키와 실시간 음성·전사·TTS 모델명
  private final String apiBase;
  private final String apiKey;
  private final String realtimeModel;
  private final String transcriptionModel;
  private final String ttsModel;
  // OpenAI 음성 API 호출에 쓰는 HTTP 클라이언트
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  // 발급한 실시간 마이크 연결 ID → 사용자·공급자 통화 정보
  private final ConcurrentHashMap<UUID, VoiceInputCall> calls = new ConcurrentHashMap<>();

  // 생성자
  public VoiceService(ObjectMapper json, EvermeSettingsService evermeSettingsService,
      @Value("${ai.api-base}") String apiBase,
      @Value("${spring.ai.openai.api-key}") String apiKey,
      @Value("${ai.realtime-model}") String realtimeModel,
      @Value("${ai.transcription-model}") String transcriptionModel,
      @Value("${ai.tts-model}") String ttsModel) {
    this.json = json;
    this.evermeSettingsService = evermeSettingsService;
    this.apiBase = apiBase.replaceAll("/+$", "");
    this.apiKey = apiKey;
    this.realtimeModel = realtimeModel;
    this.transcriptionModel = transcriptionModel;
    this.ttsModel = ttsModel;
  }

  // 저장된 답변(구간)을 TTS 모델로 읽어 만들어지는 대로 PCM(24kHz·16bit·모노) 조각을 output에 쓴다.
  // 첫 조각을 쓰기 전 실패는 예외로 알리고, 이미 일부를 보낸 뒤의 실패는 응답을 더 바꿀 수 없으므로 기록만 남기고 스트림을 끝낸다.
  // 화면이 재생을 멈추면 연결을 끊으므로, 다음 조각 쓰기에 실패하는 즉시 생성을 멈추고 IOException을 던진다.
  public void streamAnswerSpeech(String email, String text, OutputStream output)
      throws IOException {
    String voice = evermeSettingsService.getVoiceCode(email);
    long startedAt = System.nanoTime();
    boolean[] written = { false };
    try {
      generateSpeech(text, voice, pcm -> {
        try {
          output.write(pcm);
          output.flush();
          written[0] = true;
        } catch (IOException failure) {
          throw new UncheckedIOException(failure);
        }
      });
      log.info("owner_speech_segment req={} chars={} totalMs={}", Log.requestNumber(), text.length(),
          (System.nanoTime() - startedAt) / 1_000_000);
    } catch (UncheckedIOException disconnected) {
      throw disconnected.getCause();
    } catch (RuntimeException failure) {
      if (!written[0]) throw failure;
      log.warn("owner_speech_stream_stopped req={} reason={}", Log.requestNumber(), failure.getMessage());
    }
  }

  // 답변 스트리밍 중에 첫 구간 음성을 만들며 만들어지는 PCM 조각을 바로 onPcm에 넘긴다.
  // onPcm이 예외를 던지면(요청 종료) 생성을 멈춘다.
  public void prepareFirstSegmentSpeech(String email, String firstSegment, Consumer<byte[]> onPcm) {
    String voice = evermeSettingsService.getVoiceCode(email);
    generateSpeech(firstSegment, voice, onPcm);
  }

  // 저장된 설정을 변경하지 않고 선택한 목소리의 인사말을 WAV로 만든다. 지원하지 않는 목소리는 400이다.
  public byte[] getVoicePreview(String email, String voice) {
    if (!VOICES.contains(voice)) throw ApiException.badRequest("지원하지 않는 목소리입니다.");
    return wav(generateSpeech(VOICE_PREVIEW_TEXT, voice, null));
  }

  // 읽으면 안 되는 표기(마크다운·이모지·주소)를 정리한 뒤 TTS 모델로 읽은 PCM을 만든다(onPcm이 있으면 조각으로 넘긴다).
  // 정리 후 읽을 내용이 없으면(이모지만 있는 구간 등) 구간 순서를 유지하도록 0.1초 무음을 돌려준다.
  private byte[] generateSpeech(String answer, String voice, Consumer<byte[]> onPcm) {
    String speech = SpeechText.forTts(answer);
    if (speech.length() > 4096) throw ApiException.badRequest("음성으로 읽을 답변이 너무 깁니다.");
    if (speech.isEmpty()) {
      byte[] silence = new byte[4800];
      if (onPcm != null) onPcm.accept(silence);
      return silence;
    }
    return synthesizeSpeech(speech, voice, onPcm);
  }

  // Speech API(/audio/speech)로 원문을 그대로 읽은 PCM(24kHz·16bit·모노)을 받는다. onPcm이 없을 때만 전체를 돌려준다.
  // 응답은 만들어지는 대로 조각(chunked)으로 오므로 onPcm이 있으면 첫 조각은 바로, 이후는 0.2초 단위로 모아 넘긴다.
  // 90초가 지나면 응답 스트림을 닫아 읽기를 멈춘다. onPcm이 CancellationException을 던지면(요청 종료) 중단으로 본다.
  private byte[] synthesizeSpeech(String answer, String voice, Consumer<byte[]> onPcm) {
    CompletableFuture<HttpResponse<InputStream>> call = null;
    CompletableFuture<Void> deadline = new CompletableFuture<Void>().orTimeout(90, TimeUnit.SECONDS);
    try {
      String body = json.writeValueAsString(Map.of("model", ttsModel, "input", answer, "voice", voice,
          "instructions", OwnerPrompts.TTS_STYLE_PROMPT, "response_format", "pcm"));
      call = http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/audio/speech"))
          .timeout(Duration.ofSeconds(60)).header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofInputStream());
      CompletableFuture.anyOf(call, deadline).get();
      HttpResponse<InputStream> response = call.getNow(null);
      if (response == null) throw new IOException("speech timeout");
      try (InputStream in = response.body()) {
        deadline.whenComplete((ignored, failure) -> closeQuietly(in));
        if (response.statusCode() < 200 || response.statusCode() >= 300)
          throw new IOException("speech status " + response.statusCode());
        return readPcm(in, onPcm);
      }
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.badGateway("음성 생성이 중단됐습니다.");
    } catch (CancellationException failure) {
      throw ApiException.conflict("음성 생성이 중단됐습니다.");
    } catch (IOException | ExecutionException failure) {
      log.warn("owner_speech_failed reason={}", failure.getClass().getSimpleName());
      throw ApiException.badGateway("AI 응답 음성을 만들지 못했습니다.");
    } finally {
      deadline.complete(null);
      if (call != null && !call.isDone()) call.cancel(true);
    }
  }

  // PCM 응답을 끝까지 읽는다. onPcm이 없으면 전체를 모아 돌려주고, 있으면 모으지 않고 조각으로 넘긴 뒤 빈 배열을 돌려준다.
  // 조각은 샘플(2바이트)이 쪼개지지 않게 짝수 길이로만 넘긴다. 받은 내용이 없으면 실패로 본다.
  private static byte[] readPcm(InputStream in, Consumer<byte[]> onPcm) throws IOException {
    ByteArrayOutputStream pending = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int threshold = onPcm == null ? Integer.MAX_VALUE : FIRST_CHUNK_BYTES;
    long received = 0;
    int read;
    while ((read = in.read(buffer)) != -1) {
      received += read;
      pending.write(buffer, 0, read);
      if (pending.size() >= threshold) {
        flushPcm(pending, onPcm, false);
        threshold = NEXT_CHUNK_BYTES;
      }
    }
    if (received == 0) throw new IOException("speech empty");
    if (onPcm == null) return pending.toByteArray();
    flushPcm(pending, onPcm, true);
    return new byte[0];
  }

  private static void flushPcm(ByteArrayOutputStream pending, Consumer<byte[]> onPcm, boolean last) {
    byte[] bytes = pending.toByteArray();
    int length = last ? bytes.length : bytes.length - bytes.length % 2;
    pending.reset();
    if (length < bytes.length) pending.write(bytes, length, bytes.length - length);
    if (length > 0) onPcm.accept(Arrays.copyOf(bytes, length));
  }

  private static void closeQuietly(InputStream in) {
    try {
      in.close();
    } catch (IOException ignored) {
      // 이미 닫힌 스트림이다.
    }
  }

  // 24kHz·16bit·모노 PCM에 44바이트 WAV 헤더를 붙인다.
  private static byte[] wav(byte[] pcm) {
    ByteBuffer header = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
    header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    header.putInt(36 + pcm.length);
    header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
    header.putInt(16).putShort((short) 1).putShort((short) 1);
    header.putInt(24000).putInt(48000).putShort((short) 2).putShort((short) 16);
    header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
    return header.array();
  }

  // 인증된 사용자의 SDP만 중계하며 모델·발화 감지·자동 응답 정책은 서버에서 결정한다.
  // 이 연결은 듣기·발화 감지·전사만 한다. create_response·interrupt_response가 모두 false라 모델은 대답하지 않고
  // VAD 이벤트만 보낸다. 답변 음성은 TTS가 요청마다 현재 목소리 설정으로 만들므로 출력 설정은 두지 않는다.
  // 발화 감지 threshold는 기본값(0.5)보다 높여 주변 소음이 발화로 잡히는 일을 줄인다(작게 말하면 놓칠 수 있다).
  // sdp는 필수 @RequestBody라 null이 아니다.
  public Map<String, String> connectVoiceInput(String email, String sdp) {
    if (sdp.length() > 65536 || !sdp.startsWith("v=0") || !sdp.contains("m=audio")) {
      throw ApiException.badRequest("올바른 음성 연결 정보가 필요합니다.");
    }
    String boundary = "everme-" + UUID.randomUUID();
    try {
      String session = json.writeValueAsString(Map.of(
          "type", "realtime", "model", realtimeModel,
          "audio", Map.of("input", Map.of(
              "transcription", Map.of("model", transcriptionModel, "language", "ko", "prompt", OwnerPrompts.VOICE_INPUT_PROMPT),
              "noise_reduction", Map.of("type", "near_field"),
              "turn_detection", Map.of("type", "server_vad", "threshold", 0.65,
                  "prefix_padding_ms", 300, "silence_duration_ms", 700,
                  "create_response", false, "interrupt_response", false)))));
      String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"sdp\"\r\n"
          + "Content-Type: application/sdp\r\n\r\n" + sdp
          + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"session\"\r\n"
          + "Content-Type: application/json\r\n\r\n" + session + "\r\n--" + boundary + "--\r\n";
      HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls"))
          .timeout(Duration.ofSeconds(45)).header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        throw ApiException.badGateway("실시간 음성 연결을 시작하지 못했습니다. 잠시 후 다시 시도해 주세요.");
      }
      String location = response.headers().firstValue("Location").orElse("");
      String providerId = location.substring(location.lastIndexOf('/') + 1);
      if (!providerId.matches("[A-Za-z0-9_-]{1,200}") || !response.body().startsWith("v=0")) {
        throw ApiException.badGateway("음성 연결 응답을 확인하지 못했습니다.");
      }
      UUID id = UUID.randomUUID();
      VoiceInputCall call = new VoiceInputCall(email, providerId);
      calls.put(id, call);
      // 탭 강제 종료 등으로 종료 요청이 유실돼도 서버의 연결 정보를 회수한다.
      CompletableFuture.delayedExecutor(15, TimeUnit.MINUTES).execute(() -> {
        if (calls.remove(id, call)) hangup(call);
      });
      return Map.of("id", id.toString(), "sdp", response.body());
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.badGateway("음성 연결이 중단됐습니다.");
    } catch (IOException failure) {
      throw ApiException.badGateway("음성 서버에 연결하지 못했습니다.");
    }
  }

  // 발급받은 사용자만 자신의 통화를 종료할 수 있다. 이미 종료된 요청도 성공 처리한다.
  public void disconnectVoiceInput(String email, UUID id) {
    VoiceInputCall call = calls.get(id);
    if (call == null || !call.getEmail().equals(email)) return;
    if (calls.remove(id, call)) hangup(call);
  }

  // 공급자 쪽 통화를 비동기로 종료한다. 실패해도 응답을 막지 않는다.
  private void hangup(VoiceInputCall call) {
    http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls/" + call.getProviderId() + "/hangup"))
        .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + apiKey)
        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
        .exceptionally(failure -> null);
  }
}
