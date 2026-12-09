package com.example.everme.conversation.support;

import java.util.concurrent.ExecutionException;
import com.example.everme.common.Log;
import java.util.concurrent.FutureTask;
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

  public byte[] finish(String savedFirstSegment) throws InterruptedException, ExecutionException {
    if (task == null) start(savedFirstSegment);
    if (!prefix.equals(savedFirstSegment)) {
      close();
      throw new IllegalStateException("저장된 답변과 음성 준비 구간이 다릅니다.");
    }
    return task.get();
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

  @Override
  public void close() {
    if (task != null && !retained) task.cancel(true);
  }
}
