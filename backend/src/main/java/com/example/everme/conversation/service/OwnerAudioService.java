package com.example.everme.conversation.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.example.everme.common.Log;
import com.example.everme.conversation.prompt.OwnerPrompts;
import com.example.everme.conversation.support.AnswerAudioSegments;
import com.example.everme.conversation.support.AudioCacheKey;
import com.example.everme.conversation.support.AudioCall;
import com.example.everme.conversation.support.AudioJob;
import com.example.everme.conversation.support.AudioKey;
import com.example.everme.conversation.support.CachedAudio;
import com.example.everme.conversation.support.SpeechText;
import com.example.everme.exception.ApiException;
import com.example.everme.member.service.EvermeSettingsService;
import com.fasterxml.jackson.databind.ObjectMapper;

// 실시간 마이크 연결(전사는 Realtime 세션에서 수행)과 저장된 AI 답변의 음성 생성(TTS 모델)·재생 준비를 관리한다.
@Service
public class OwnerAudioService {
  // 상수
  private static final Logger log = LoggerFactory.getLogger(OwnerAudioService.class);
  // 지원하는 Realtime 목소리 코드
  // 목소리를 추가하면 MemberController.updateSettings의 @Pattern과 everme_settings의 CHECK 제약(everme-settings-defaults.sql)도 함께 바꾼다.
  private static final List<String> VOICES = List.of(
      "alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse", "marin", "cedar");
  // 모든 목소리에 같은 미리듣기 인사말을 쓴다.
  private static final String VOICE_PREVIEW_TEXT = "안녕하세요. 이 목소리로 이야기할게요.";
  // 생성한 음성 캐시의 유지 시간·최대 개수·최대 용량
  private static final long AUDIO_CACHE_TTL_NANOS = Duration.ofMinutes(2).toNanos();
  private static final int AUDIO_CACHE_MAX_ENTRIES = 32;
  private static final int AUDIO_CACHE_MAX_BYTES = 16 * 1024 * 1024;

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
  private final ConcurrentHashMap<UUID, AudioCall> calls = new ConcurrentHashMap<>();
  // 진행 중인 음성 생성 작업. 한 답변의 여러 구간이 동시에 만들어질 수 있어 키마다 여러 작업을 두고, 중단 요청 때 함께 취소한다.
  // 같은 문장의 중복 생성은 cachedAudio가 진행 중인 결과를 공유해 막는다.
  private final ConcurrentHashMap<AudioKey, Set<AudioJob>> active = new ConcurrentHashMap<>();
  // 사용자·목소리·원문별 생성 음성 캐시. audioCache 객체로 동기화한다.
  private final Map<AudioCacheKey, CachedAudio> audioCache = new LinkedHashMap<>();

  // 생성자
  public OwnerAudioService(ObjectMapper json, EvermeSettingsService evermeSettingsService,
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

  // 서버 종료 시 진행 중인 음성 생성을 중단한다.
  @PreDestroy
  void cancelAudioJobs() {
    for (Set<AudioJob> jobs : active.values()) {
      for (AudioJob job : jobs) job.cancel();
    }
  }

  // 저장된 답변을 TTS 모델로 읽은 WAV를 반환한다. 짧은 답변은 캐시를 함께 쓴다.
  public byte[] getOrGenerateAnswerAudio(String email, Long conversationId, Long messageId, String answer) {
    String voice = evermeSettingsService.getVoiceCode(email);
    Supplier<byte[]> generate = () -> generateAudio(new AudioKey(email, conversationId, messageId), answer, voice);
    if (answer.length() > 320) return generate.get();
    return cachedAudio(email, voice, answer, generate);
  }

  // 스트리밍 요청마다 독립된 작업으로 준비해 다른 대화·미리듣기 작업과 충돌하지 않게 한다.
  public byte[] prepareFirstSegmentAudio(String email, UUID requestId, String firstSegment) {
    String voice = evermeSettingsService.getVoiceCode(email);
    return cachedAudio(email, voice, firstSegment,
        () -> generateAudio(new AudioKey(email, null, null, requestId), firstSegment, voice));
  }

  // 사용자·목소리·원문이 모두 같은 생성 완료 음성만 재사용하며 진행 중 요청도 공유한다.
  private byte[] cachedAudio(String email, String voice, String text, Supplier<byte[]> generate) {
    AudioCacheKey key = new AudioCacheKey(email, voice, text);
    CachedAudio entry;
    boolean producer;
    synchronized (audioCache) {
      pruneAudioCache();
      entry = audioCache.get(key);
      producer = entry == null;
      if (producer) {
        entry = new CachedAudio();
        audioCache.put(key, entry);
        pruneAudioCache();
      }
    }
    long startedAt = System.nanoTime();
    try {
      if (producer) {
        byte[] wav = generate.get();
        synchronized (audioCache) { entry.setBytes(wav.length); pruneAudioCache(); }
        entry.getCompleted().complete(wav);
      }
      byte[] wav = entry.getCompleted().get(90, TimeUnit.SECONDS);
      log.info("owner_audio_segment req={} cacheHit={} waitMs={}", Log.requestNumber(), !producer, (System.nanoTime() - startedAt) / 1_000_000);
      return wav;
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.badGateway("음성 재생 대기가 중단됐습니다.");
    } catch (ExecutionException | TimeoutException failure) {
      if (failure.getCause() instanceof RuntimeException cause) throw cause;
      throw ApiException.badGateway("음성 재생을 준비하지 못했습니다.");
    } catch (RuntimeException failure) {
      if (producer) entry.getCompleted().completeExceptionally(failure);
      throw failure;
    } finally {
      if (entry.getCompleted().isCompletedExceptionally()) {
        synchronized (audioCache) { audioCache.remove(key, entry); }
      }
    }
  }

  // 만료된 캐시를 지우고, 개수·용량 한도를 넘으면 오래된 항목부터 지운다. audioCache 잠금 안에서 호출한다.
  private void pruneAudioCache() {
    long now = System.nanoTime();
    audioCache.values().removeIf(entry -> now - entry.getCreatedAt() >= AUDIO_CACHE_TTL_NANOS);
    int bytes = 0;
    for (CachedAudio entry : audioCache.values()) bytes += entry.getBytes();
    Iterator<Map.Entry<AudioCacheKey, CachedAudio>> iterator = audioCache.entrySet().iterator();
    while (iterator.hasNext() && (audioCache.size() > AUDIO_CACHE_MAX_ENTRIES || bytes > AUDIO_CACHE_MAX_BYTES)) {
      bytes -= iterator.next().getValue().getBytes();
      iterator.remove();
    }
  }

  // 첫 구간을 짧게 만들어 전체 답변의 음성 생성이 끝나기 전에 생성된 구간부터 재생한다.
  public List<String> splitAnswerIntoAudioSegments(String answer) {
    return AnswerAudioSegments.split(answer);
  }

  // 저장된 설정을 변경하지 않고 선택한 목소리의 인사말을 생성한다. 지원하지 않는 목소리는 400이다.
  public byte[] getVoicePreview(String email, String voice) {
    if (!VOICES.contains(voice)) throw ApiException.badRequest("지원하지 않는 목소리입니다.");
    // 같은 목소리를 다시 들으면 캐시(2분)에서 바로 반환한다.
    return cachedAudio(email, voice, VOICE_PREVIEW_TEXT,
        () -> generateAudio(new AudioKey(email, null, null), VOICE_PREVIEW_TEXT, voice));
  }

  // 읽으면 안 되는 표기(마크다운·이모지·주소)를 정리한 뒤 TTS 모델로 읽은 음성을 만든다.
  // 정리 후 읽을 내용이 없으면(이모지만 있는 구간 등) 구간 순서를 유지하도록 0.1초 무음을 돌려준다.
  private byte[] generateAudio(AudioKey key, String answer, String voice) {
    String speech = SpeechText.forTts(answer);
    if (speech.length() > 4096) throw ApiException.badRequest("음성으로 읽을 답변이 너무 깁니다.");
    if (speech.isEmpty()) return wav(new byte[4800]);
    AudioJob job = new AudioJob();
    active.compute(key, (ignored, jobs) -> {
      Set<AudioJob> running = jobs == null ? ConcurrentHashMap.newKeySet() : jobs;
      running.add(job);
      return running;
    });
    try {
      return synthesizeSpeech(job, speech, voice);
    } finally {
      active.computeIfPresent(key, (ignored, jobs) -> {
        jobs.remove(job);
        return jobs.isEmpty() ? null : jobs;
      });
    }
  }

  // Speech API(/audio/speech)로 원문을 그대로 읽은 PCM(24kHz·16bit·모노)을 받아 WAV로 감싼다.
  // 중단 요청(job.cancel)이 오면 대기를 멈추고 진행 중인 HTTP 호출도 취소한다.
  private byte[] synthesizeSpeech(AudioJob job, String answer, String voice) {
    CompletableFuture<HttpResponse<byte[]>> call = null;
    try {
      String body = json.writeValueAsString(Map.of("model", ttsModel, "input", answer, "voice", voice,
          "instructions", OwnerPrompts.TTS_STYLE_PROMPT, "response_format", "pcm"));
      call = http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/audio/speech"))
          .timeout(Duration.ofSeconds(60)).header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
      call.whenComplete((response, failure) -> {
        if (failure != null) job.getCompleted().completeExceptionally(failure);
        else if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body().length == 0)
          job.getCompleted().completeExceptionally(new IllegalStateException("speech status " + response.statusCode()));
        else job.getCompleted().complete(wav(response.body()));
      });
      return job.getCompleted().get(90, TimeUnit.SECONDS);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      job.cancel();
      throw ApiException.badGateway("음성 생성이 중단됐습니다.");
    } catch (CancellationException failure) {
      throw ApiException.conflict("음성 생성이 중단됐습니다.");
    } catch (IOException | ExecutionException | TimeoutException failure) {
      if (job.getCancelled().get()) throw ApiException.conflict("음성 생성이 중단됐습니다.");
      log.warn("owner_audio_speech_failed reason={}", failure.getClass().getSimpleName());
      throw ApiException.badGateway("AI 응답 음성을 만들지 못했습니다.");
    } finally {
      if (call != null && !call.isDone()) call.cancel(true);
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

  // 진행 중인 음성 생성만 중단한다(그 답변의 모든 구간). 이미 내려간 오디오 재생은 클라이언트가 멈춰야 한다.
  public boolean cancelAudioGeneration(String email, Long conversationId, Long messageId) {
    Set<AudioJob> jobs = active.get(new AudioKey(email, conversationId, messageId));
    if (jobs == null || jobs.isEmpty()) return false;
    for (AudioJob job : jobs) job.cancel();
    return true;
  }

  // 인증된 사용자의 SDP만 중계하며 모델·목소리·자동 응답 정책은 서버에서 결정한다.
  // sdp는 필수 @RequestBody라 null이 아니다.
  public Map<String, String> connectRealtime(String email, String sdp) {
    if (sdp.length() > 65536 || !sdp.startsWith("v=0") || !sdp.contains("m=audio")) {
      throw ApiException.badRequest("올바른 음성 연결 정보가 필요합니다.");
    }
    String voice = evermeSettingsService.getVoiceCode(email);
    String boundary = "everme-" + UUID.randomUUID();
    try {
      String session = json.writeValueAsString(Map.of(
          "type", "realtime", "model", realtimeModel, "output_modalities", List.of("audio"),
          "audio", Map.of("input", Map.of(
              "transcription", Map.of("model", transcriptionModel, "language", "ko", "prompt", OwnerPrompts.VOICE_INPUT_PROMPT),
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
        throw ApiException.badGateway("실시간 음성 연결을 시작하지 못했습니다. 잠시 후 다시 시도해 주세요.");
      }
      String location = response.headers().firstValue("Location").orElse("");
      String providerId = location.substring(location.lastIndexOf('/') + 1);
      if (!providerId.matches("[A-Za-z0-9_-]{1,200}") || !response.body().startsWith("v=0")) {
        throw ApiException.badGateway("음성 연결 응답을 확인하지 못했습니다.");
      }
      UUID id = UUID.randomUUID();
      AudioCall call = new AudioCall(email, providerId);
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
  public void disconnectRealtime(String email, UUID id) {
    AudioCall call = calls.get(id);
    if (call == null || !call.getEmail().equals(email)) return;
    if (calls.remove(id, call)) hangup(call);
  }

  // 공급자 쪽 통화를 비동기로 종료한다. 실패해도 응답을 막지 않는다.
  private void hangup(AudioCall call) {
    http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls/" + call.getProviderId() + "/hangup"))
        .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + apiKey)
        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
        .exceptionally(failure -> null);
  }
}
