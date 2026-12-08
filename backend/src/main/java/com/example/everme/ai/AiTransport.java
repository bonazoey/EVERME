package com.example.everme.ai;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import javax.net.ssl.SSLException;

import com.example.everme.common.Log;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonParser;

import lombok.extern.slf4j.Slf4j;

// Spring AI와 Responses 호출의 HTTP 오류 기록 및 중단 가능한 재시도를 담당한다.
@Slf4j
public final class AiTransport {

  // 필드
  private final ObjectMapper json;
  private final String key;
  private final String base;
  private final RestClient client;
  private final HttpClient streamClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
  private final ThreadLocal<Integer> retries = ThreadLocal.withInitial(() -> 0);

  // 생성자
  public AiTransport(ObjectMapper json, String key, String base) {
    this.json = json;
    this.key = key;
    this.base = base;
    client =
        createRestClientBuilder()
            .baseUrl(base.replaceAll("/+$", ""))
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + key)
            .build();
  }

  public RestClient.Builder createRestClientBuilder() {
    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(Duration.ofMinutes(5));
    return RestClient.builder()
        .requestFactory(factory)
        .requestInterceptor(this::exchange)
        .defaultStatusHandler(
            HttpStatusCode::isError,
            (request, response) -> {
              throw new ApiException(
                  response.getStatusCode().value() == 429 ? 429 : 502,
                  "OpenAI 요청 실패 (HTTP "
                      + response.getStatusCode().value()
                      + "). 설정과 모델 접근 권한을 확인해 주세요.");
            });
  }

  // 모델 요청을 처리하는 메소드
  // 요청 본문 Map은 RestClient의 Jackson 변환기가 직렬화하고, 응답 JSON 객체는 Map으로 받는다.
  @SuppressWarnings("unchecked")
  public Map<String, Object> executeRequest(String route, Map<String, Object> body) {
    return body == null
        ? client.get().uri(route).retrieve().body(Map.class)
        : client
            .post()
            .uri(route)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .retrieve()
            .body(Map.class);
  }

  public void beginRequestTracking() {
    retries.set(0);
  }

  // 스트림 본문은 버퍼링·자동 재시도하지 않고 완료 이벤트까지 순차 처리한다.
  public Map<String, Object> stream(String route, Map<String, Object> body,
      Consumer<String> onText, BooleanSupplier cancelled) {
    if (key.isBlank()) throw new ApiException(503, "OPENAI_API_KEY를 설정해 주세요.");
    AtomicReference<InputStream> active = new AtomicReference<>();
    AtomicBoolean finished = new AtomicBoolean();
    java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(
        URI.create(base.replaceAll("/+$", "") + route))
        .timeout(Duration.ofMinutes(5)).header("Authorization", "Bearer " + key)
        .header("Content-Type", "application/json").header("Accept", "text/event-stream")
        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(JsonUtils.write(json, body))).build();
    CompletableFuture<HttpResponse<InputStream>> pending =
        streamClient.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
    long deadline = System.nanoTime() + Duration.ofMinutes(5).toNanos();
    Thread worker = Thread.currentThread();
    Thread watcher = Thread.ofVirtual().name("responses-cancel").start(() -> {
      try {
        while (!finished.get()) {
          if (cancelled.getAsBoolean() || worker.isInterrupted() || System.nanoTime() >= deadline) {
            pending.cancel(true);
            InputStream stream = active.get();
            if (stream != null) stream.close();
            return;
          }
          Thread.sleep(50);
        }
      } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
      catch (IOException ignored) { /* 닫힌 연결은 호출 스레드에서 처리한다. */ }
    });
    try (Log.Timing timing = Log.timing("http" + route + ".stream")) {
      HttpResponse<InputStream> response = pending.get();
      try (InputStream stream = response.body()) {
        active.set(stream);
        if (cancelled.getAsBoolean()) throw new CancellationException();
        log.info("ai_http req={} route={} status={} retries=0 mode=stream", Log.requestNumber(), route, response.statusCode());
        if (response.statusCode() < 200 || response.statusCode() >= 300)
          throw new ApiException(response.statusCode() == 429 ? 429 : 502, "OpenAI 스트리밍 요청 실패 (HTTP " + response.statusCode() + ").");
        Map<String, Object> result = readEvents(stream, onText, cancelled);
        timing.success();
        return result;
      }
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new CancellationException();
    } catch (IOException | ExecutionException failure) {
      if (cancelled.getAsBoolean() || worker.isInterrupted()) throw new CancellationException();
      throw new ApiException(502, "OpenAI 스트리밍 연결이 완료되지 않았습니다.");
    } finally {
      finished.set(true);
      pending.cancel(true);
      watcher.interrupt();
    }
  }

  // SSE data 행을 이벤트 단위로 합쳐 UTF-8 분할·여러 줄·usage 전용 완료를 처리한다.
  Map<String, Object> readEvents(InputStream stream, Consumer<String> onText,
      BooleanSupplier cancelled) throws IOException {
    BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    StringBuilder data = new StringBuilder();
    Map<String, Object> completed = null;
    String line;
    while ((line = reader.readLine()) != null) {
      if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
      if (line.isEmpty()) {
        if (data.isEmpty()) continue;
        Map<String, Object> event = JsonUtils.map(json.readerFor(Object.class)
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readValue(data.toString()));
        data.setLength(0);
        String type = JsonUtils.text(event.get("type"));
        if ("response.output_text.delta".equals(type)) onText.accept(JsonUtils.text(event.get("delta")));
        else if ("response.completed".equals(type)) {
          completed = JsonUtils.map(event.get("response"));
          break;
        } else if (Set.of("error", "response.failed", "response.incomplete").contains(type)) {
          logStreamError(type, event);
          throw ApiException.badGateway("모델 스트리밍 응답이 완료되지 않았습니다.");
        }
      } else if (line.startsWith("data:")) {
        if (!data.isEmpty()) data.append('\n');
        data.append(line.substring(5).stripLeading());
      }
    }
    if (completed == null || !"completed".equals(completed.get("status"))) {
      log.warn("ai_stream_error req={} type=missing_completed status={}", Log.requestNumber(),
          completed == null ? "none" : logValue(JsonUtils.text(completed.get("status"), "unavailable")));
      throw ApiException.badGateway("모델 스트리밍 완료 응답이 없습니다.");
    }
    return completed;
  }

  // 스트림 중 받은 error·response.failed·response.incomplete 이벤트의 원인을 기록하는 메소드
  private void logStreamError(String type, Map<String, Object> event) {
    Object response = event.get("response");
    Object error = "error".equals(type)
        ? (event.get("error") != null ? event.get("error") : event)
        : JsonUtils.path(response, "error");
    log.warn("ai_stream_error req={} type={} errorCode={} errorType={} errorMessage={} incompleteReason={}",
        Log.requestNumber(),
        type,
        logValue(JsonUtils.text(JsonUtils.path(error, "code"), "unavailable")),
        logValue(JsonUtils.text(JsonUtils.path(error, "type"), "unavailable")),
        logValue(JsonUtils.text(JsonUtils.path(error, "message"), "unavailable")),
        logValue(JsonUtils.text(JsonUtils.path(JsonUtils.path(response, "incomplete_details"), "reason"),
            "unavailable")));
  }

  public String baseUrl() {
    return base;
  }

  public int retries() {
    return retries.get();
  }

  public void endRequestTracking() {
    retries.remove();
  }

  private ClientHttpResponse exchange(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    if (key.isBlank()) {
      throw new ApiException(503, "OPENAI_API_KEY를 설정해 주세요.");
    }
    try (Log.Timing timing = Log.timing("http" + request.getURI().getPath())) {
      for (int attempt = 0; ; attempt++) {
        checkInterrupted();
        BufferedResponse response;
        try (ClientHttpResponse raw = execution.execute(request, body)) {
          response =
              new BufferedResponse(
                  raw.getStatusCode(),
                  raw.getStatusText(),
                  raw.getHeaders(),
                  raw.getBody().readAllBytes());
        } catch (IOException failure) {
          if (!retryableConnection(failure) || attempt >= 4) {
            throw failure;
          }
          waitRetry(attempt, 0, request.getURI().getPath());
          continue;
        }
        int status = response.status.value();
        if (status >= 400) {
          logProviderError(request, response, attempt + 1);
        }
        boolean retry =
            status >= 500 && status <= 599 || status == 429 && !quotaError(response.bytes);
        if (retry && attempt < 4) {
          waitRetry(
              attempt,
              retryAfter(response.headers.getFirst("Retry-After")),
              request.getURI().getPath());
          continue;
        }
        log.info(
            "ai_http route={} status={} retries={}",
            request.getURI().getPath(),
            status,
            retries());
        if (status >= 200 && status < 300) {
          timing.success();
        }
        return response;
      }
    }
  }

  // 재시도 전 OpenAI 오류 원인과 요청 식별자를 기록하는 메소드
  private void logProviderError(HttpRequest request, BufferedResponse response, int attempt) {
    Object error = null;
    try {
      error = JsonUtils.path(json.readValue(response.bytes, Object.class), "error");
    } catch (IOException ignored) {
      // JSON이 아닌 오류 응답은 본문 대신 상태 코드와 요청 ID로 추적한다.
    }
    log.warn(
        "http_error req={} route={} status={} attempt={}"
            + " errorCode={} errorType={} errorMessage={}",
        Log.requestNumber(),
        request.getURI().getPath(),
        response.status.value(),
        attempt,
        logValue(JsonUtils.text(JsonUtils.path(error, "code"), "unavailable")),
        logValue(JsonUtils.text(JsonUtils.path(error, "type"), "unavailable")),
        logValue(JsonUtils.text(JsonUtils.path(error, "message"), "unavailable")));
  }

  private String logValue(String value) {
    if (value == null) {
      return "unavailable";
    }
    String safe = key.isBlank() ? value : value.replace(key, "[REDACTED]");
    safe = safe.replaceAll("[\\p{Cntrl}\\u2028\\u2029]", " ");
    return safe.substring(0, Math.min(safe.length(), 2000));
  }

  private boolean quotaError(byte[] body) {
    try {
      Object error = JsonUtils.path(json.readValue(body, Object.class), "error");
      return "insufficient_quota".equals(JsonUtils.text(JsonUtils.path(error, "type")))
          || Set.of(
                  "insufficient_quota",
                  "credit_balance_exhausted",
                  "organization_usage_limit_exceeded",
                  "billing_hard_limit_reached",
                  "billing_not_active")
              .contains(JsonUtils.text(JsonUtils.path(error, "code")));
    } catch (IOException ignored) {
      return false;
    }
  }

  static boolean retryableConnection(IOException failure) {
    return !(failure instanceof SSLException);
  }

  static long retryAfter(String value) {
    if (value == null) {
      return 0;
    }
    try {
      return Math.max(0, (long) (Double.parseDouble(value) * 1000));
    } catch (Exception ignored) {
      try {
        return Math.max(
            0,
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
                - System.currentTimeMillis());
      } catch (Exception invalid) {
        return 0;
      }
    }
  }

  private void waitRetry(int attempt, long specified, String route) throws IOException {
    long wait =
        specified > 0 ? specified : (1000L << attempt) + ThreadLocalRandom.current().nextLong(251);
    log.info(
        "http_retry req={} route={} attempt={} waitMs={}",
        Log.requestNumber(),
        route,
        attempt + 1,
        wait);
    long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wait);
    try {
      while (System.nanoTime() < end) {
        checkInterrupted();
        Thread.sleep(
            Math.min(100, Math.max(1, TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()))));
      }
      checkInterrupted();
      retries.set(retries.get() + 1);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new InterruptedIOException("Retry interrupted");
    }
  }

  private void checkInterrupted() throws InterruptedIOException {
    if (Thread.currentThread().isInterrupted()) {
      throw new InterruptedIOException("Retry interrupted");
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  private static class BufferedResponse
      implements ClientHttpResponse  {
    private HttpStatusCode status;
    private String text;
    private HttpHeaders headers;
    private byte[] bytes;

    public HttpStatusCode getStatusCode() {
      return status;
    }

    public String getStatusText() {
      return text;
    }

    public HttpHeaders getHeaders() {
      return headers;
    }

    public InputStream getBody() {
      return new ByteArrayInputStream(bytes);
    }

    public void close() {}
  }
}
