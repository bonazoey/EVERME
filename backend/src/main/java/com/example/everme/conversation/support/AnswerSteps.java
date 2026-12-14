package com.example.everme.conversation.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

// 사용자 대화 답변 한 건의 진행 단계(질문 이해·기록 찾기·원문 읽기·생각·답변 작성)를 기록하고 화면에 알린다.
// 대변인 대화(ViewerAnswerControl)와 같은 모양(stage·steps·elapsedMs)이라 화면이 같은 진행 표시를 쓴다.
public final class AnswerSteps {
  // 진행 알림을 받는 함수. 받는 값은 현재 단계(stage), 지금까지의 단계 목록(steps), 시작 뒤 지난 시간(elapsedMs)이다.
  private final Consumer<Map<String, Object>> listener;
  private final long startedNanos = System.nanoTime();
  // 단계마다 이름(stage), 요청 시작부터 그 단계가 시작된 시각(atMs), 검색 단계면 찾은 건수(count)를 둔다.
  // 같은 단계를 이어서 다시 알리면 새 줄을 만들지 않는다. 요청을 받은 순간부터 "질문 이해" 단계로 본다.
  private final List<Map<String, Object>> steps = new ArrayList<>(List.of(step("planning", 0)));

  public AnswerSteps(Consumer<Map<String, Object>> listener) {
    this.listener = listener;
  }

  // 진행 표시가 필요 없는 요청(스트림이 아닌 답변 생성)용이다.
  public static AnswerSteps none() {
    return new AnswerSteps(progress -> { });
  }

  // 진행 단계를 기록하고 알린다. 지금 단계와 같으면 알리지 않는다.
  public void status(String stage) {
    Map<String, Object> event;
    synchronized (steps) {
      if (stage.equals(steps.getLast().get("stage"))) return;
      steps.add(step(stage, elapsedMs()));
      event = progress();
    }
    listener.accept(event);
  }

  // 지금 단계(검색)에서 찾은 건수를 더해 알린다. 같은 검색을 이어서 여러 번 하면 건수가 쌓인다.
  public void found(int count) {
    Map<String, Object> event;
    synchronized (steps) {
      Map<String, Object> current = steps.getLast();
      int before = current.get("count") instanceof Integer value ? value : 0;
      current.put("count", before + Math.max(count, 0));
      event = progress();
    }
    listener.accept(event);
  }

  // 화면에 보낼 진행 상태: 현재 단계, 단계 목록(복사본), 시작 뒤 지난 시간
  public Map<String, Object> progress() {
    synchronized (steps) {
      List<Object> copy = new ArrayList<>();
      for (Map<String, Object> step : steps) copy.add(new LinkedHashMap<>(step));
      Map<String, Object> result = new LinkedHashMap<>();
      result.put("stage", steps.getLast().get("stage"));
      result.put("steps", copy);
      result.put("elapsedMs", elapsedMs());
      return result;
    }
  }

  // 답변과 함께 저장할 진행 요약: 단계 목록과 전체 걸린 시간(totalMs). 화면이 답변 위에 "기록 4건 확인 · 17초"로 접어 둔다.
  public Map<String, Object> summary() {
    Map<String, Object> progress = progress();
    Map<String, Object> saved = new LinkedHashMap<>();
    saved.put("steps", progress.get("steps"));
    saved.put("totalMs", progress.get("elapsedMs"));
    return saved;
  }

  private long elapsedMs() {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }

  private static Map<String, Object> step(String stage, long atMs) {
    Map<String, Object> step = new LinkedHashMap<>();
    step.put("stage", stage);
    step.put("atMs", atMs);
    return step;
  }
}
