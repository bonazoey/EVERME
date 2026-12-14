package com.example.everme.conversation.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

// 대변인 답변 한 건의 진행 단계 알림과 중지 요청을 관리한다.
// 저장을 시작한 뒤에는 중지 요청을 받지 않아, 질문·답변이 반쯤 저장되거나 저장 뒤 문맥 갱신이 끊기지 않게 한다.
// 중지하면 답변을 만드는 작업 스레드를 깨워 진행 중인 AI 호출을 끊는다.
public final class ViewerAnswerControl {
  private final String viewerEmail;
  // 진행 알림을 받는 함수. 받는 값은 현재 단계(stage), 지금까지의 단계 목록(steps), 시작 뒤 지난 시간(elapsedMs)이다.
  private final Consumer<Map<String, Object>> status;
  // 다른 대화를 보다 돌아온 화면이 진행 중인 답변을 다시 찾을 수 있게 남기는 정보(대화 ID·요청 ID·질문·시작 시각·현재 단계)
  private final Long sessionId;
  private final UUID requestId;
  private final String question;
  private final Instant startedAt = Instant.now();
  private final long startedNanos = System.nanoTime();
  private volatile String stage = "planning";
  // 화면의 진행 단계 목록. 단계마다 이름(stage), 요청 시작부터 그 단계가 시작된 시각(atMs), 검색 단계면 찾은 건수(count)를 둔다.
  // 같은 단계를 이어서 다시 알리면 새 줄을 만들지 않는다. 요청을 받은 순간부터 "질문 이해" 단계로 본다.
  private final List<Map<String, Object>> steps = new ArrayList<>(List.of(step("planning", 0)));
  // 검증 전 답변 초안(지금까지 받은 문장 전체)과 초안을 화면에 보내는 함수
  private volatile String draft = "";
  private volatile Consumer<String> draftListener = text -> {};
  // 근거 확인을 마쳐 확정된 답변(저장 전)을 받는 함수. 음성 대화는 여기서 첫 구간 음성을 만들기 시작한다.
  private volatile Consumer<Map<String, Object>> confirmedListener = answer -> {};
  private Thread worker;
  private boolean cancelled;
  private boolean saving;

  public ViewerAnswerControl(String viewerEmail, Consumer<Map<String, Object>> status) {
    this(viewerEmail, null, null, null, status);
  }

  public ViewerAnswerControl(String viewerEmail, Long sessionId, UUID requestId, String question, Consumer<Map<String, Object>> status) {
    this.viewerEmail = viewerEmail;
    this.sessionId = sessionId;
    this.requestId = requestId;
    this.question = question;
    this.status = status;
  }

  // 진행 알림·중지가 필요 없는 일반 요청(스트림이 아닌 질문)용 제어 객체를 만든다.
  public static ViewerAnswerControl none() {
    return new ViewerAnswerControl(null, progress -> {});
  }

  public String getViewerEmail() {
    return viewerEmail;
  }

  public Long getSessionId() {
    return sessionId;
  }

  public UUID getRequestId() {
    return requestId;
  }

  public String getQuestion() {
    return question;
  }

  public Instant getStartedAt() {
    return startedAt;
  }

  // 가장 최근에 알린 진행 단계(planning·records·thinking·writing·…·checking)
  public String getStage() {
    return stage;
  }

  public String getDraft() {
    return draft;
  }

  // 초안을 받을 함수를 정한다(스트림 요청만 쓴다).
  public void onDraft(Consumer<String> listener) {
    this.draftListener = listener;
  }

  // 검증 전 답변 초안을 기록하고 알린다. 중지된 뒤에는 보내지 않는다.
  // 첫 초안 문장이 오면 "생각 정리"가 끝나고 "답변 작성" 단계가 시작된 것으로 알린다.
  public void draft(String text) {
    this.draft = text;
    if (!"writing".equals(stage) && text != null && !text.isBlank()) status("writing");
    if (!isCancelled()) draftListener.accept(text);
  }

  // 확정된 답변을 받을 함수를 정한다(음성 스트림 요청만 쓴다).
  public void onConfirmed(Consumer<Map<String, Object>> listener) {
    this.confirmedListener = listener;
  }

  // 근거 확인을 마친 답변을 알린다. 이후 저장 전 재확인에서 실패할 수 있으므로 받는 쪽은 저장 실패(error)에 대비한다.
  public void confirmed(Map<String, Object> answer) {
    if (!isCancelled()) confirmedListener.accept(answer);
  }

  // 답변을 만드는 작업 스레드를 연결한다.
  public synchronized void attach(Thread worker) {
    this.worker = worker;
  }

  // 진행 단계를 기록하고 알린다. 중지된 뒤에는 보내지 않는다.
  public void status(String stage) {
    Map<String, Object> event;
    synchronized (steps) {
      this.stage = stage;
      if (!stage.equals(steps.getLast().get("stage"))) steps.add(step(stage, elapsedMs()));
      event = progress();
    }
    if (!isCancelled()) status.accept(event);
  }

  // 지금 단계(검색)에서 찾은 건수를 더해 알린다. 같은 검색을 이어서 여러 번 하면 건수가 쌓인다.
  public void found(int count) {
    Map<String, Object> event;
    synchronized (steps) {
      Map<String, Object> current = steps.getLast();
      current.put("count", (current.get("count") instanceof Integer before ? before : 0) + Math.max(count, 0));
      event = progress();
    }
    if (!isCancelled()) status.accept(event);
  }

  // 화면에 보낼 진행 상태: 현재 단계, 단계 목록(복사본), 시작 뒤 지난 시간. 저장 답변에도 같은 모양으로 남긴다.
  public Map<String, Object> progress() {
    synchronized (steps) {
      List<Object> copy = new ArrayList<>();
      for (Map<String, Object> step : steps) copy.add(new LinkedHashMap<>(step));
      Map<String, Object> result = new LinkedHashMap<>();
      result.put("stage", stage);
      result.put("steps", copy);
      result.put("elapsedMs", elapsedMs());
      return result;
    }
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

  public synchronized boolean isCancelled() {
    return cancelled;
  }

  // 저장 직전에 호출한다. 이미 중지됐으면 false를 돌려 저장하지 않게 하고, 아니면 이후 중지 요청을 막는다.
  public synchronized boolean beginSave() {
    if (cancelled) return false;
    saving = true;
    return true;
  }

  // 중지한다. 저장을 시작했거나 이미 중지했으면 아무것도 하지 않고 false를 돌려준다.
  public synchronized boolean cancel() {
    if (saving || cancelled) return false;
    cancelled = true;
    if (worker != null) worker.interrupt();
    return true;
  }
}
