package com.example.everme.ai;

import java.util.function.BooleanSupplier;

// 진행 중인 HTTP 호출은 유지하면서 후속 재시도 대기를 중단하도록 연결한다.
public final class AiCallContext implements AutoCloseable {
  // 필드
  private static final ThreadLocal<BooleanSupplier> CURRENT = new ThreadLocal<>();
  private static final ThreadLocal<Runnable> RETRY = new ThreadLocal<>();
  private final BooleanSupplier previous = CURRENT.get();
  private final Runnable previousRetry = RETRY.get();

  // 생성자
  public AiCallContext(BooleanSupplier running) {
    this(running, () -> {});
  }

  public AiCallContext(BooleanSupplier running, Runnable retry) {
    CURRENT.set(running);
    RETRY.set(retry);
  }

  static boolean retryAllowed() {
    return CURRENT.get() == null || CURRENT.get().getAsBoolean();
  }

  static void retrying() {
    if (RETRY.get() != null) {
      RETRY.get().run();
    }
  }

  @Override
  public void close() {
    if (previous == null) {
      CURRENT.remove();
    } else {
      CURRENT.set(previous);
    }
    if (previousRetry == null) {
      RETRY.remove();
    } else {
      RETRY.set(previousRetry);
    }
  }
}
