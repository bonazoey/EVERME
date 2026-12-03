package com.example.everme.common;

import java.util.UUID;

import org.slf4j.MDC;

import lombok.extern.slf4j.Slf4j;

// 프롬프트·응답 본문·인증 정보를 남기지 않고 처리 단계별 시간을 측정한다.
@Slf4j
public final class Timing implements AutoCloseable {

  // 필드
  private final String operation;
  private final String requestId;
  private final String previousId;
  private final long start = System.nanoTime();
  private long last = start;
  private boolean successful;

  // 생성자
  public Timing(String operation) {
    this.operation = operation;
    previousId = MDC.get("requestId");
    requestId = previousId == null ? UUID.randomUUID().toString() : previousId;
    MDC.put("requestId", requestId);
    log.info(
        "timing event=start operation={} requestId={}",
        operation,
        requestId);
  }

  public void mark(String phase) {
    long now = System.nanoTime();
    log.info(
        "timing event=phase operation={} requestId={} phase={} elapsedMs={} totalMs={}",
        operation,
        requestId,
        phase,
        (now - last) / 1_000_000,
        (now - start) / 1_000_000);
    last = now;
  }

  public void success() {
    successful = true;
  }

  @Override
  public void close() {
    log.info(
        "timing event=end operation={} requestId={} outcome={} totalMs={}",
        operation,
        requestId,
        successful ? "success" : "failure",
        (System.nanoTime() - start) / 1_000_000);
    if (previousId == null) {
      MDC.remove("requestId");
    } else {
      MDC.put("requestId", previousId);
    }
  }
}
