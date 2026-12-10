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
        cancel("unspecified");
    }

    public void cancel(String reason) {
        org.slf4j.LoggerFactory.getLogger(ActiveConversationStream.class).info(
                "owner_stream_cancel req={} worker={} reason={} alreadyCancelled={} workerAlive={} callerThread={}",
                com.example.everme.common.Log.requestNumber(), worker.getName(), reason, cancelled.get(), worker.isAlive(),
                Thread.currentThread().getName());
        cancelled.set(true);
        // JDBC 저장·롤백 중 소켓을 끊지 않는다. 생성 루프는 취소 플래그로 중단한다.
    }
}
