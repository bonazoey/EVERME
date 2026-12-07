package com.example.everme.conversation.support;

import java.util.concurrent.atomic.AtomicBoolean;
import lombok.AllArgsConstructor;
import lombok.Getter;

// 실행 중인 사용자 대화 스트림의 소유자와 취소 상태·작업 스레드를 관리한다.
@AllArgsConstructor
public final class ActiveConversationStream {
    @Getter
    private final String email;
    private final AtomicBoolean cancelled;
    private final Thread worker;

    public void cancel() {
        cancelled.set(true);
        worker.interrupt();
    }
}
