package com.example.everme.support;

import java.util.function.Consumer;

// 대변인 답변 한 건의 진행 단계 알림과 중지 요청을 관리한다.
// 저장을 시작한 뒤에는 중지 요청을 받지 않아, 질문·답변이 반쯤 저장되거나 저장 뒤 문맥 갱신이 끊기지 않게 한다.
// 중지하면 답변을 만드는 작업 스레드를 깨워 진행 중인 AI 호출을 끊는다.
public final class ViewerAnswerControl {
  private final String viewerEmail;
  private final Consumer<String> status;
  private Thread worker;
  private boolean cancelled;
  private boolean saving;

  public ViewerAnswerControl(String viewerEmail, Consumer<String> status) {
    this.viewerEmail = viewerEmail;
    this.status = status;
  }

  // 진행 알림·중지가 필요 없는 일반 요청(스트림이 아닌 질문)용 제어 객체를 만든다.
  public static ViewerAnswerControl none() {
    return new ViewerAnswerControl(null, stage -> {});
  }

  public String getViewerEmail() {
    return viewerEmail;
  }

  // 답변을 만드는 작업 스레드를 연결한다.
  public synchronized void attach(Thread worker) {
    this.worker = worker;
  }

  // 진행 단계를 알린다. 중지된 뒤에는 보내지 않는다.
  public void status(String stage) {
    if (!isCancelled()) status.accept(stage);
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
