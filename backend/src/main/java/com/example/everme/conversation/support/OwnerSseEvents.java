package com.example.everme.conversation.support;

import com.example.everme.conversation.dto.QueryResponse;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// 대화 실행 콜백을 기존 SSE 응답 형식으로 변환한다.
// 화면이 다른 대화방으로 이동해 연결이 끊겨도 답변 생성·저장은 계속되도록, 전송 실패는 작업 실패로 올리지 않고 이후 전송만 멈춘다.
public final class OwnerSseEvents implements OwnerStreamEvents {
  private final SseEmitter emitter;
  private volatile boolean detached;

  public OwnerSseEvents(SseEmitter emitter) {
    this.emitter = emitter;
  }

  @Override
  public void ready(UUID requestId) { send("ready", Map.of("requestId", requestId.toString())); }

  @Override
  public void session(Long sessionId, String topic) { send("session", Map.of("id", sessionId, "topic", topic)); }

  @Override
  public void status(Map<String, Object> progress) { send("status", progress); }

  @Override
  public void delta(String text) { send("delta", Map.of("text", text)); }

  @Override
  public void audioChunk(byte[] pcm, int segmentEnd) {
    send("audio_chunk", Map.of("pcm", Base64.getEncoder().encodeToString(pcm), "segmentEnd", segmentEnd));
  }

  @Override
  public void audioEnd() { send("audio_end", Map.of()); }

  @Override
  public void audioSegments(int segmentCount) { send("audio_segments", Map.of("segmentCount", segmentCount)); }

  @Override
  public void audioError(String message) { send("audio_error", Map.of("message", message)); }

  @Override
  public void done(Map<String, Object> result) { send("done", QueryResponse.Detail.from(result)); }

  @Override
  public void failed(String message) {
    send("error", Map.of("message", message));
    complete();
  }

  @Override
  public synchronized void complete() {
    if (detached) return;
    try {
      emitter.complete();
    } catch (RuntimeException closed) {
      detached = true;
    }
  }

  // 끊긴 연결에 보내면 IOException(쓰기 실패)이나 IllegalStateException(이미 완료된 emitter)이 난다.
  // 첫 구간 음성은 음성 준비 스레드가 답변 스트리밍과 동시에 보내므로 전송을 직렬화한다.
  private synchronized void send(String name, Object data) {
    if (detached) return;
    try {
      emitter.send(SseEmitter.event().name(name).data(data));
    } catch (IOException | IllegalStateException closed) {
      detached = true;
    }
  }
}
