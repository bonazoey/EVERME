package com.example.everme.conversation.service;

import com.example.everme.member.service.MemberDataService;
import com.example.everme.member.service.EvermeSettingsService;

import com.example.everme.conversation.entity.SessionMessages;

import java.util.Locale;

import java.text.Normalizer;

import com.example.everme.common.Log;

import org.slf4j.LoggerFactory;

import jakarta.annotation.PreDestroy;

import java.util.Iterator;

import java.util.concurrent.CompletionStage;

import com.example.everme.exception.ApiException;
import com.example.everme.conversation.prompt.OwnerPrompts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import com.example.everme.conversation.support.AnswerAudioSegments;
import com.example.everme.conversation.support.AudioCacheKey;
import com.example.everme.conversation.support.AudioCall;
import com.example.everme.conversation.support.AudioConnectionKey;
import com.example.everme.conversation.support.AudioKey;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Supplier;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

// 실시간 마이크 연결·음성 전사와 저장된 AI 답변의 음성 생성·재생 준비를 관리한다.
@Service
public class OwnerAudioService {
  private static final List<String> VOICES = List.of("alloy", "ash", "ballad", "coral", "echo",
      "sage", "shimmer", "verse", "marin", "cedar");
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private final ObjectMapper json;
  private final EvermeSettingsService evermeSettingsService;
  private final String apiBase;
  private final String apiKey;
  private final String realtimeModel;
  private final String transcriptionModel;
  private final ConcurrentHashMap<UUID, AudioCall> calls = new ConcurrentHashMap<>();

  private final ConcurrentHashMap<AudioKey, AudioJob> active = new ConcurrentHashMap<>();
    private final Map<AudioConnectionKey, AudioListener> idleAudioConnections = new LinkedHashMap<>();

    private synchronized AudioListener takeAudioConnection(AudioConnectionKey key) {
        AudioListener listener = idleAudioConnections.remove(key);
        if (listener == null || listener.usable()) return listener;
        listener.close();
        return null;
    }

    private synchronized void releaseAudioConnection(AudioConnectionKey key, AudioListener listener) {
        if (!listener.usable()) { listener.close(); return; }
        listener.clearJob();
        AudioListener previous = idleAudioConnections.put(key, listener);
        long idleVersion = ++listener.idleVersion;
        if (previous != null) previous.close();
        while (idleAudioConnections.size() > 32) {
            Iterator<AudioListener> iterator = idleAudioConnections.values().iterator();
            AudioListener oldest = iterator.next();
            iterator.remove();
            oldest.close();
        }
        CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS).execute(() -> {
            synchronized (OwnerAudioService.this) {
                if (listener.idleVersion == idleVersion && idleAudioConnections.remove(key, listener)) listener.close();
            }
        });
    }

    @PreDestroy
    synchronized void closeAudioConnections() {
        for (AudioListener listener : idleAudioConnections.values()) listener.close();
        idleAudioConnections.clear();
        for (AudioJob job : active.values()) job.cancel();
    }
  private final Map<AudioCacheKey, CachedAudio> audioCache = new LinkedHashMap<>();
  private static final long AUDIO_CACHE_TTL_NANOS = Duration.ofMinutes(2).toNanos();
  private static final int AUDIO_CACHE_MAX_ENTRIES = 32;
  private static final int AUDIO_CACHE_MAX_BYTES = 16 * 1024 * 1024;

  private static class CachedAudio {
    private final CompletableFuture<byte[]> completed = new CompletableFuture<>();
    private final long createdAt = System.nanoTime();
    private int bytes;
  }

  static class AudioJob {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();
    private final AtomicReference<AudioJob> child = new AtomicReference<>();
    final CompletableFuture<byte[]> completed = new CompletableFuture<>();

    void cancel() {
      cancelled.set(true);
      completed.completeExceptionally(new AudioCancelledException());
      AudioJob attempt = child.get();
      if (attempt != null) attempt.cancel();
      WebSocket connection = socket.get();
      if (connection != null) connection.abort();
    }
  }

  public OwnerAudioService(ObjectMapper json, EvermeSettingsService evermeSettingsService,
      @Value("${ai.api-base}") String apiBase,
      @Value("${spring.ai.openai.api-key}") String apiKey,
      @Value("${ai.realtime-model}") String realtimeModel,
      @Value("${ai.transcription-model}") String transcriptionModel) {
    this.json = json;
    this.evermeSettingsService = evermeSettingsService;
    this.apiBase = apiBase.replaceAll("/+$", "");
    this.apiKey = apiKey;
    this.realtimeModel = realtimeModel;
    this.transcriptionModel = transcriptionModel;
  }

  // 업로드한 음성을 전사한다. 전사 결과를 대화 메시지로 저장하지는 않는다.
  public String transcribeAudio(MultipartFile file) {
    if (file == null || file.isEmpty() || file.getSize() > 10_000_000) {
      throw ApiException.badRequest("10MB 이하의 음성 파일을 올려 주세요.");
    }
    String type = file.getContentType();
    String format = type == null ? "" : type.split(";", 2)[0].strip();
    String extension = switch (format) {
      case "audio/webm", "video/webm" -> "webm";
      case "audio/wav", "audio/x-wav", "audio/wave" -> "wav";
      case "audio/mpeg", "audio/mp3" -> "mp3";
      case "audio/mp4" -> "mp4";
      case "audio/x-m4a" -> "m4a";
      case "audio/ogg" -> "ogg";
      case "audio/flac" -> "flac";
      default -> "";
    };
    if (extension.isEmpty()) {
      throw ApiException.badRequest("지원하는 음성 파일을 올려 주세요.");
    }
    String boundary = "everme-" + UUID.randomUUID();
    try {
      byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n"
          + transcriptionModel + "\r\n--" + boundary
          + "\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nko\r\n--" + boundary
          + "\r\nContent-Disposition: form-data; name=\"prompt\"\r\n\r\n" + OwnerPrompts.VOICE_INPUT_PROMPT + "\r\n--" + boundary
          + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording." + extension + "\"\r\n"
          + "Content-Type: " + format + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
      byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
      HttpRequest request = HttpRequest.newBuilder(URI.create(apiBase + "/audio/transcriptions"))
          .timeout(Duration.ofSeconds(90)).header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(prefix, file.getBytes(), suffix))).build();
      HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw ApiException.badGateway("음성을 인식하지 못했습니다.");
      String text = json.readTree(response.body()).path("text").asText().strip();
      if (text.isEmpty()) throw ApiException.badGateway("음성에서 말을 찾지 못했습니다.");
      return text;
    } catch (IOException failure) {
      throw ApiException.badGateway("음성 인식 요청을 처리하지 못했습니다.");
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.badGateway("음성 인식이 중단됐습니다.");
    }
  }

  // Realtime 모델의 PCM 조각을 WAV로 묶어 반환한다.
  public byte[] getOrGenerateAnswerAudio(String email, Long conversationId, Long messageId, String answer) {
    String voice = evermeSettingsService.getVoiceCode(email);
    if (voice == null || !VOICES.contains(voice)) voice = "marin";
    String selectedVoice = voice;
    Supplier<byte[]> generate = () -> generateAudio(new AudioKey(email, conversationId, messageId), answer, selectedVoice);
    return answer.length() <= 320 ? cachedAudio(email, voice, answer, generate) : generate.get();
  }

  // 스트리밍 요청마다 독립된 작업으로 준비해 다른 대화·미리듣기 작업과 충돌하지 않게 한다.
  public byte[] prepareFirstSegmentAudio(String email, UUID requestId, String firstSegment) {
    String voice = evermeSettingsService.getVoiceCode(email);
    if (voice == null || !VOICES.contains(voice)) voice = "marin";
    String selectedVoice = voice;
    return cachedAudio(email, voice, firstSegment,
        () -> generateAudio(new AudioKey(email, null, null, requestId), firstSegment, selectedVoice));
  }

  // 사용자·목소리·원문이 모두 같은 검증 완료 음성만 재사용하며 진행 중 요청도 공유한다.
  byte[] cachedAudio(String email, String voice, String text, Supplier<byte[]> generate) {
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
        synchronized (audioCache) { entry.bytes = wav.length; pruneAudioCache(); }
        entry.completed.complete(wav);
      }
      byte[] wav = entry.completed.get(90, TimeUnit.SECONDS);
      LoggerFactory.getLogger(OwnerAudioService.class).info(
          "owner_audio_segment req={} cacheHit={} waitMs={}", Log.requestNumber(), !producer, (System.nanoTime() - startedAt) / 1_000_000);
      return wav;
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw ApiException.badGateway("음성 재생 대기가 중단됐습니다.");
    } catch (ExecutionException | TimeoutException failure) {
      if (failure.getCause() instanceof RuntimeException cause) throw cause;
      throw ApiException.badGateway("음성 재생을 준비하지 못했습니다.");
    } catch (RuntimeException failure) {
      if (producer) entry.completed.completeExceptionally(failure);
      throw failure;
    } finally {
      if (entry.completed.isCompletedExceptionally()) {
        synchronized (audioCache) { audioCache.remove(key, entry); }
      }
    }
  }

  private void pruneAudioCache() {
    long now = System.nanoTime();
    audioCache.values().removeIf(entry -> now - entry.createdAt >= AUDIO_CACHE_TTL_NANOS);
    int bytes = audioCache.values().stream().mapToInt(entry -> entry.bytes).sum();
    Iterator<Map.Entry<AudioCacheKey, CachedAudio>> iterator = audioCache.entrySet().iterator();
    while (iterator.hasNext() && (audioCache.size() > AUDIO_CACHE_MAX_ENTRIES || bytes > AUDIO_CACHE_MAX_BYTES)) {
      bytes -= iterator.next().getValue().bytes;
      iterator.remove();
    }
  }

  // 첫 구간을 짧게 만들어 전체 답변의 음성 생성이 끝나기 전에 검증된 구간부터 재생한다.
  public List<String> splitAnswerIntoAudioSegments(String answer) {
    return AnswerAudioSegments.split(answer);
  }

  // 저장된 설정을 변경하지 않고 선택한 목소리의 인사말을 생성한다.
  public byte[] getVoicePreview(String email, String voice) {
    if (voice == null || !VOICES.contains(voice)) throw ApiException.badRequest("지원하지 않는 목소리입니다.");
    String name = switch (voice) {
      case "marin" -> "마린"; case "cedar" -> "시더"; case "alloy" -> "알로이";
      case "ash" -> "애쉬"; case "ballad" -> "발라드"; case "coral" -> "코랄";
      case "echo" -> "에코"; case "sage" -> "세이지"; case "shimmer" -> "쉬머";
      case "verse" -> "버스"; default -> throw ApiException.badRequest("지원하지 않는 목소리입니다.");
    };
    return generateAudio(new AudioKey(email, null, null), "안녕하세요. " + name + "이에요.", voice);
  }

  private byte[] generateAudio(AudioKey key, String answer, String voice) {
    if (answer.length() > 4096) throw ApiException.badRequest("음성으로 읽을 답변이 너무 깁니다.");
    AudioJob parent = new AudioJob();
    if (active.putIfAbsent(key, parent) != null) throw ApiException.conflict("이미 음성을 생성 중입니다.");
    try {
      return retryMismatchedAudio(() -> generateAudioAttempt(parent, key.getEmail(), answer, voice));
    } finally {
      active.remove(key, parent);
    }
  }

  // 일시적인 원문 불일치만 한 번 재생성한다. 취소·네트워크 오류는 재시도하지 않는다.
  byte[] retryMismatchedAudio(Supplier<byte[]> generate) {
    for (int attempt = 0; attempt < 2; attempt++) {
      try { return generate.get(); }
      catch (TranscriptMismatchException failure) {
        if (attempt == 1) break;
        LoggerFactory.getLogger(OwnerAudioService.class).warn("owner_audio_transcript_mismatch retry=1");
      }
    }
    throw ApiException.badGateway("화면 답변과 다른 음성이 생성되어 재생을 차단했습니다. 다시 시도해 주세요.");
  }

  private byte[] generateAudioAttempt(AudioJob parent, String email, String answer, String voice) {
    AudioJob job = new AudioJob();
    parent.child.set(job);
    if (parent.cancelled.get() || Thread.currentThread().isInterrupted()) {
      job.cancel();
      throw ApiException.conflict("음성 생성이 중단됐습니다.");
    }
    AudioConnectionKey connectionKey = new AudioConnectionKey(email, voice);
    AudioListener listener = takeAudioConnection(connectionKey);
    AudioListener selected = listener == null ? new AudioListener(voice) : listener;
    try {
      if (selected.socket == null) {
        URI endpoint = URI.create(apiBase.replaceFirst("^http", "ws") + "/realtime?model=" + realtimeModel);
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
          .header("Authorization", "Bearer " + apiKey)
          .buildAsync(endpoint, selected).whenComplete((socket, failure) -> {
            if (failure != null) selected.fail(failure);
            else {
              job.socket.set(socket);
              if (job.cancelled.get()) socket.abort();
            }
          });
      } else job.socket.set(selected.socket);
      selected.ready.get(10, TimeUnit.SECONDS);
      selected.start(job, answer);
      return job.completed.get(90, TimeUnit.SECONDS);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      job.cancel();
      throw ApiException.badGateway("음성 생성이 중단됐습니다.");
    } catch (CancellationException failure) {
      throw ApiException.conflict("음성 생성이 중단됐습니다.");
    } catch (ExecutionException | TimeoutException failure) {
      boolean cancelled = parent.cancelled.get() || job.cancelled.get();
      job.cancel();
      if (cancelled || failure.getCause() instanceof AudioCancelledException) {
        throw ApiException.conflict("음성 생성이 중단됐습니다.");
      }
      if (failure.getCause() instanceof TranscriptMismatchException mismatch) {
        throw mismatch;
      }
      throw ApiException.badGateway("AI 응답 음성을 만들지 못했습니다.");
    } finally {
      if (!job.cancelled.get() && job.completed.isDone() && !job.completed.isCompletedExceptionally()) {
        releaseAudioConnection(connectionKey, selected);
      } else selected.close();
    }
  }

  // 진행 중인 음성 생성만 중단한다. 이미 내려간 오디오 재생은 클라이언트가 멈춰야 한다.
  public boolean cancelAudioGeneration(String email, Long conversationId, Long messageId) {
    AudioJob job = active.get(new AudioKey(email, conversationId, messageId));
    if (job == null) return false;
    job.cancel();
    return true;
  }

    // 표기 차이를 정규화하되 숫자 발음이나 다른 단어까지 같은 것으로 취급하지 않는다.
    private String normalizeTranscript(String text) {
        return Normalizer
            .normalize(text, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[\\p{P}\\p{Z}\\s]", "");
    }

  static class TranscriptMismatchException extends RuntimeException {}
  static class AudioCancelledException extends RuntimeException {}

  class AudioListener implements WebSocket.Listener {
    private AudioJob job;
    private String answer;
    private final String voice;
    private final StringBuilder incoming = new StringBuilder();
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    private String transcript = "";
    private volatile WebSocket socket;
    private volatile boolean closed;
    private long idleVersion;
    private final long openedAt = System.nanoTime();
    private final CompletableFuture<Void> ready = new CompletableFuture<>();

    AudioListener(String voice) {
      this.voice = voice;
    }

    synchronized boolean usable() {
        return !closed && System.nanoTime() - openedAt < Duration.ofMinutes(10).toNanos()
            && socket != null && !socket.isInputClosed() && !socket.isOutputClosed();
    }

    synchronized void clearJob() {
        job = null;
        answer = null;
        pcm.reset();
        transcript = "";
    }

    synchronized void fail(Throwable failure) {
        closed = true;
        ready.completeExceptionally(failure);
        if (job != null) job.completed.completeExceptionally(failure);
    }

    synchronized void close() {
        closed = true;
        if (socket != null) socket.abort();
    }

    synchronized void start(AudioJob next, String text) {
        job = next;
        answer = text;
        pcm.reset();
        transcript = "";
        if (!usable() || job.cancelled.get()) {
            job.completed.completeExceptionally(new AudioCancelledException());
            return;
        }
        try {
            socket.sendText(json.writeValueAsString(Map.of("type", "response.create", "response",
                Map.of("conversation", "none", "output_modalities", List.of("audio"), "instructions", OwnerPrompts.VOICE_OUTPUT_PROMPT,
                    "input", List.of(Map.of("type", "message", "role", "user", "content",
                        List.of(Map.of("type", "input_text", "text", answer))))))), true)
                .whenComplete((ignored, failure) -> { if (failure != null) fail(failure); });
        } catch (IOException failure) { fail(failure); }
    }

    @Override
    public void onOpen(WebSocket socket) {
      this.socket = socket;
      if (closed) { socket.abort(); return; }
      socket.request(1);
      try {
        socket.sendText(json.writeValueAsString(Map.of("type", "session.update", "session",
            Map.of("type", "realtime", "audio", Map.of("output", Map.of("voice", voice,
                "format", Map.of("type", "audio/pcm", "rate", 24000)))))), true)
            .whenComplete((ignored, failure) -> { if (failure != null) fail(failure); });
      } catch (IOException failure) {
        fail(failure);
      }
    }

    @Override
    public synchronized CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
      if (closed) return CompletableFuture.completedFuture(null);
      incoming.append(data);
      if (last) {
        try {
          JsonNode event = json.readTree(incoming.toString());
          String type = event.path("type").asText();
          if ("session.updated".equals(type)) {
            ready.complete(null);
          } else if ("error".equals(type)) {
            fail(new IllegalStateException("음성 API 오류"));
          } else if (job == null || job.cancelled.get()) {
            // 유휴 세션 이벤트는 다음 구간에 포함하지 않는다.
          } else if ("response.output_audio.delta".equals(type)) {
            pcm.writeBytes(Base64.getDecoder().decode(event.path("delta").asText()));
            if (pcm.size() > 20_000_000) {
              job.completed.completeExceptionally(new IllegalStateException("음성 응답이 너무 깁니다."));
              socket.abort();
            }
          } else if ("response.output_audio_transcript.done".equals(type)) {
            transcript = event.path("transcript").asText();
          } else if ("response.done".equals(type)) {
            StringBuilder finalTranscript = new StringBuilder();
            for (JsonNode item : event.path("response").path("output")) {
              for (JsonNode content : item.path("content")) {
                if (content.hasNonNull("transcript")) finalTranscript.append(content.path("transcript").asText());
              }
            }
            if (!finalTranscript.isEmpty()) transcript = finalTranscript.toString();
            if (!"completed".equals(event.path("response").path("status").asText()) || pcm.size() == 0) {
              job.completed.completeExceptionally(new IllegalStateException("음성 응답이 완료되지 않았습니다."));
            } else if (transcript.isBlank() || !normalizeTranscript(answer).equals(normalizeTranscript(transcript))) {
              // 표기 차이를 제외하고 음성 모델이 문장을 다시 쓴 경우 해당 PCM을 전달하지 않는다.
              job.completed.completeExceptionally(new TranscriptMismatchException());
            } else {
              job.completed.complete(wav(pcm.toByteArray()));
            }
          }
        } catch (Exception failure) {
          fail(failure);
        } finally {
          incoming.setLength(0);
        }
      }
      socket.request(1);
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
      fail(new IllegalStateException("음성 연결이 종료됐습니다."));
      return CompletableFuture.completedFuture(null);
    }

    @Override
    public void onError(WebSocket socket, Throwable failure) {
      fail(failure);
    }
  }

  private byte[] wav(byte[] pcm) {
    ByteBuffer header = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
    header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    header.putInt(36 + pcm.length);
    header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
    header.putInt(16).putShort((short) 1).putShort((short) 1);
    header.putInt(24000).putInt(48000).putShort((short) 2).putShort((short) 16);
    header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
    return header.array();
  }
  // 인증된 사용자의 SDP만 중계하며 모델·목소리·자동 응답 정책은 서버에서 결정한다.
  public Map<String, String> connectRealtime(String email, String sdp) {
    if (sdp == null || sdp.length() > 65536 || !sdp.startsWith("v=0") || !sdp.contains("m=audio")) {
      throw ApiException.badRequest("올바른 음성 연결 정보가 필요합니다.");
    }
    String voice = evermeSettingsService.getVoiceCode(email);
    if (!VOICES.contains(voice == null ? "" : voice)) voice = "marin";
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

  private void hangup(AudioCall call) {
    http.sendAsync(HttpRequest.newBuilder(URI.create(apiBase + "/realtime/calls/" + call.getProviderId() + "/hangup"))
        .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + apiKey)
        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding())
        .exceptionally(failure -> null);
  }
    public byte[] getOrGenerateAnswerAudio(String email, SessionMessages message) {
        return getOrGenerateAnswerAudio(email, message.getSessionId(), message.getId(), message.getAssistantText());
    }

    public boolean cancelAudioGeneration(String email, SessionMessages message) {
        return cancelAudioGeneration(email, message.getSessionId(), message.getId());
    }
}
