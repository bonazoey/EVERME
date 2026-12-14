package com.example.everme.conversation.support;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import com.example.everme.common.Log;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

// 음성 대화에서 첫 구간의 음성을 답변 스트리밍 중에 만든다. 만들어지는 PCM 조각을 저장을 기다리지 않고
// listener로 바로 넘겨 재생을 일찍 시작하게 한다.
public final class StreamingAnswerAudio implements AutoCloseable {
  // 첫 구간 음성을 받는 쪽. 모두 음성 준비 스레드에서 호출되며 close 뒤에는 호출되지 않는다.
  public interface Listener {
    // 24kHz·16bit·모노 PCM 조각
    void chunk(String text, byte[] pcm);
    void end(String text);
    void failed(String text, RuntimeException failure);
  }

  // generate(원문, PCM 조각 콜백)는 음성을 만들며 조각을 콜백에 넘긴다.
  private final BiConsumer<String, Consumer<byte[]>> generate;
  private final Listener listener;
  private final Object lock = new Object();
  private boolean closed;
  private final StringBuilder text = new StringBuilder();
  private FutureTask<Void> task;
  private String prefix;
  private long startedAt;
  private volatile long finishedAt;

  public StreamingAnswerAudio(BiConsumer<String, Consumer<byte[]>> generate, Listener listener) {
    this.generate = generate;
    this.listener = listener;
  }

  public void append(String delta) {
    if (task != null) return;
    text.append(delta);
    int end = SpeechText.findFirstSegmentEnd(text.toString(), false);
    if (end > 0) start(text.substring(0, end));
  }

  // 답변 생성이 끝났을 때 부른다. 한 문장짜리 짧은 답변처럼 생성 중에는 첫 구간 경계(문장 끝 뒤 공백)를 찾지 못한
  // 경우에도 저장을 기다리지 않고 완성된 답변으로 첫 구간 음성을 바로 만들기 시작한다.
  public void complete(String answer) {
    if (task != null) return;
    int end = SpeechText.findFirstSegmentEnd(answer, true);
    if (end > 0) start(answer.substring(0, end));
  }

  private void start(String first) {
    prefix = first;
    startedAt = System.nanoTime();
    task = new FutureTask<>(() -> {
      try {
        generate.accept(first, pcm -> {
          // 요청이 끝났으면 예외로 TTS 응답 읽기를 멈춰 더 만들지 않는다.
          if (!notify(() -> listener.chunk(first, pcm))) throw new CancellationException();
        });
        notify(() -> listener.end(first));
        return null;
      } catch (RuntimeException failure) {
        notify(() -> listener.failed(first, failure));
        throw failure;
      } finally {
        finishedAt = System.nanoTime();
      }
    });
    Thread.ofVirtual().name("owner-audio-prepare").start(Log.wrap(task));
  }

  // 요청이 끝난(close) 뒤에는 응답 스트림에 보내지 않는다. 보냈으면 true다.
  private boolean notify(Runnable event) {
    synchronized (lock) {
      if (closed) return false;
      event.run();
      return true;
    }
  }

  // 첫 구간 음성 생성이 끝날 때까지 기다린다. 아직 시작하지 않았으면 저장된 첫 구간으로 시작한다.
  // 요청 스레드를 interrupt하지 않으므로 짧게 나눠 기다리며 취소를 확인하고, 취소되면 false를 반환한다.
  public boolean await(String savedFirstSegment, BooleanSupplier cancelled) throws InterruptedException, ExecutionException {
    if (task == null) start(savedFirstSegment);
    while (true) {
      if (cancelled.getAsBoolean()) return false;
      try {
        task.get(100, TimeUnit.MILLISECONDS);
        return true;
      } catch (TimeoutException waiting) {
        // 아직 준비 중이면 취소 여부를 다시 확인한다.
      }
    }
  }

  // 첫 구간으로 음성을 만든 원문이다. 아직 시작하지 않았으면 null이다.
  public String preparedText() {
    return prefix;
  }

  public long elapsedMs() {
    return startedAt == 0 ? 0 : ((finishedAt == 0 ? System.nanoTime() : finishedAt) - startedAt) / 1_000_000;
  }

  // 요청이 끝나면 더 보내지 않는다. 준비 스레드는 시작할 때 DB에서 목소리 설정을 읽으므로 interrupt하면
  // 그 조회의 JDBC 소켓이 닫힐 수 있어 interrupt하지 않는다. 진행 중인 TTS는 다음 조각에서 멈춘다.
  @Override
  public void close() {
    synchronized (lock) { closed = true; }
    if (task != null) task.cancel(false);
  }
}
