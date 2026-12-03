package com.example.everme.support;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StreamingAnswerAudioTests {
  @Test
  void preparesTheFirstSentenceBeforeTheRemainingAnswerIsComplete() throws Exception {
    AtomicReference<String> generated = new AtomicReference<>();
    CountDownLatch started = new CountDownLatch(1);
    try (var prepared = new StreamingAnswerAudio(text -> {
      generated.set(text);
      started.countDown();
      return new byte[] {1, 2};
    })) {
      prepared.append("오늘은 1.5km 걸었어요");
      assertNull(generated.get());
      prepared.append(".");
      assertNull(generated.get());
      prepared.append(" 다음 문장은 아직");
      assertTrue(started.await(5, TimeUnit.SECONDS));
      assertEquals("오늘은 1.5km 걸었어요.", generated.get());
      prepared.append(" 생성 중이에요.");
      assertArrayEquals(new byte[] {1, 2}, prepared.finish("오늘은 1.5km 걸었어요."));
    }
  }

  @Test
  void streamingAndSavedAnswerUseTheSameFirstSegmentBoundary() {
    for (String answer : List.of("짧은 답변", "첫 문장. 다음 문장입니다.",
        "첫 줄\n둘째 줄", "가".repeat(160), "😀".repeat(200), "아주 긴 답변 ".repeat(80))) {
      String expected = AnswerAudioSegments.split(answer).getFirst();
      for (int length = 1; length <= answer.length(); length++) {
        String partial = answer.substring(0, length);
        int end = AnswerAudioSegments.firstEnd(partial, false);
        if (end > 0) {
          assertEquals(expected, partial.substring(0, end));
          break;
        }
      }
    }
  }

  @Test
  void refusesPreparedAudioWhenTheSavedAnswerHasChanged() throws Exception {
    try (var prepared = new StreamingAnswerAudio(text -> new byte[] {1})) {
      prepared.append("처음 문장. 다음 문장");
      assertThrows(IllegalStateException.class, () -> prepared.finish("달라진 문장."));
    }
  }

  @Test
  void closingInterruptsAnUnfinishedAudioJob() throws Exception {
    CountDownLatch started = new CountDownLatch(1), interrupted = new CountDownLatch(1);
    var prepared = new StreamingAnswerAudio(text -> {
      started.countDown();
      try { new CountDownLatch(1).await(); }
      catch (InterruptedException failure) { interrupted.countDown(); Thread.currentThread().interrupt(); }
      return new byte[0];
    });
    prepared.append("첫 문장. ");
    assertTrue(started.await(5, TimeUnit.SECONDS));
    prepared.close();
    assertTrue(interrupted.await(5, TimeUnit.SECONDS));
  }

  @Test
  void shortAnswersWithoutSentenceBoundariesArePreparedAtCompletion() throws Exception {
    try (var prepared = new StreamingAnswerAudio(text -> text.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
      prepared.append("짧은 답변");
      assertArrayEquals("짧은 답변".getBytes(java.nio.charset.StandardCharsets.UTF_8), prepared.finish("짧은 답변"));
    }
  }

  @Test
  void savedTextAnswerCanFinishWithoutWaitingForItsAudioPreparation() throws Exception {
    CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), completed = new CountDownLatch(1);
    var prepared = new StreamingAnswerAudio(text -> {
      started.countDown();
      try { release.await(); }
      catch (InterruptedException failure) { throw new AssertionError("저장된 답변의 음성 준비가 취소됨", failure); }
      completed.countDown();
      return new byte[] {1};
    });
    prepared.append("첫 문장. 다음 문장");
    assertTrue(started.await(5, TimeUnit.SECONDS));
    assertTrue(prepared.retain("첫 문장."));
    prepared.close();
    release.countDown();
    assertTrue(completed.await(5, TimeUnit.SECONDS));
  }
}
