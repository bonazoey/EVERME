package com.example.everme.conversation.support;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.Getter;

// 음성 생성 작업 하나의 취소 상태와 결과
@Getter
public class AudioJob {
    // 필드
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final CompletableFuture<byte[]> completed = new CompletableFuture<>();

    // 작업을 취소한다. 결과를 기다리던 쪽은 CancellationException을 받는다.
    public void cancel() {
        cancelled.set(true);
        completed.cancel(false);
    }
}
