package com.example.everme.conversation.support;

import com.example.everme.conversation.dto.QueryResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// 대화 실행 콜백을 기존 SSE 응답 형식으로 변환한다.
public final class OwnerSseEvents implements OwnerStreamEvents {
  private final SseEmitter emitter;

  public OwnerSseEvents(SseEmitter emitter) {
    this.emitter = emitter;
  }

  @Override
  public void ready(UUID requestId) { send("ready", Map.of("requestId", requestId.toString())); }

  @Override
  public void delta(String text) { send("delta", Map.of("text", text)); }

  @Override
  public void audio(byte[] wav, int segmentCount) {
    send("audio", Map.of("wav", Base64.getEncoder().encodeToString(wav), "segmentCount", segmentCount));
  }

  @Override
  public void audioError(String message) { send("audio_error", Map.of("message", message)); }

  @Override
  public void done(Map<String, Object> result) { send("done", QueryResponse.Detail.from(result)); }

  @Override
  public void failed(String message) {
    try {
      send("error", Map.of("message", message));
      emitter.complete();
    } catch (RuntimeException failure) {
      emitter.completeWithError(failure);
    }
  }

  @Override
  public void complete() { emitter.complete(); }

  private void send(String name, Object data) {
    try { emitter.send(SseEmitter.event().name(name).data(data)); }
    catch (IOException failure) { throw new UncheckedIOException(failure); }
  }
}
