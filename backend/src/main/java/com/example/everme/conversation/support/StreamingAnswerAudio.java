package com.example.everme.conversation.support;

import java.util.concurrent.ExecutionException;
import com.example.everme.common.Log;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

// 첫 문장의 검증된 음성을 미리 만들되 저장된 최종 답변과 일치할 때만 반환한다.
public final class StreamingAnswerAudio implements AutoCloseable {
  private final Function<String, byte[]> generate;
  private final StringBuilder text = new StringBuilder();
  private FutureTask<byte[]> task;
  private String prefix;
  private long startedAt;
  private volatile long finishedAt;
  private boolean retained;

  public StreamingAnswerAudio(Function<String, byte[]> generate) {
    this.generate = generate;
  }

  public void append(String delta) {
    if (task != null) return;
    text.append(delta);
    int end = AnswerAudioSegments.findFirstSegmentEnd(text.toString(), false);
    if (end > 0) start(text.substring(0, end));
  }

  private void start(String first) {
    prefix = first;
    startedAt = System.nanoTime();
    task = new FutureTask<>(() -> {
      try { return generate.apply(first); }
      finally { finishedAt = System.nanoTime(); }
    });
    Thread.ofVirtual().name("owner-audio-prepare").start(Log.wrap(task));
  }

  // 준비된 첫 구간 음성을 기다린다. 요청 스레드를 interrupt하지 않으므로 짧게 나눠 기다리며 취소를 확인하고,
  // 취소되면 null을 반환한다.
  public byte[] finish(String savedFirstSegment, BooleanSupplier cancelled) throws InterruptedException, ExecutionException {
    if (task == null) start(savedFirstSegment);
    if (!prefix.equals(savedFirstSegment)) {
      close();
      throw new IllegalStateException("저장된 답변과 음성 준비 구간이 다릅니다.");
    }
    while (true) {
      if (cancelled.getAsBoolean()) return null;
      try {
        return task.get(100, TimeUnit.MILLISECONDS);
      } catch (TimeoutException waiting) {
        // 아직 준비 중이면 취소 여부를 다시 확인한다.
      }
    }
  }

  public long elapsedMs() {
    return startedAt == 0 ? 0 : ((finishedAt == 0 ? System.nanoTime() : finishedAt) - startedAt) / 1_000_000;
  }

  // 저장이 끝난 텍스트 답변의 첫 구간은 요청 종료 후에도 준비를 마쳐 재생 캐시에 넣는다.
  public boolean retain(String savedFirstSegment) {
    if (task == null) start(savedFirstSegment);
    if (!prefix.equals(savedFirstSegment)) {
      close();
      return false;
    }
    retained = true;
    return true;
  }

  // 쓰지 않을 준비 음성은 결과만 버린다. 준비 스레드는 시작할 때 DB에서 목소리 설정을 읽으므로 interrupt하면
  // 그 조회의 JDBC 소켓이 닫힐 수 있어 interrupt하지 않는다. 이미 시작한 첫 구간 TTS는 끝까지 만들어 음성 캐시에 남는다.
  @Override
  public void close() {
    if (task != null && !retained) task.cancel(false);
  }
}
