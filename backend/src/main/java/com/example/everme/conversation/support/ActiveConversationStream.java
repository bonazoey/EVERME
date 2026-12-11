package com.example.everme.conversation.support;

import java.util.concurrent.atomic.AtomicBoolean;
import lombok.AllArgsConstructor;
import lombok.Getter;

// 실행 중인 사용자 대화 스트림의 소유자와 취소 상태를 관리한다.
@AllArgsConstructor
public final class ActiveConversationStream {
    @Getter
    private final String email;
    private final AtomicBoolean cancelled;
    private final Thread worker;

    // 취소 플래그만 켠다. 작업 스레드는 단계마다 플래그를 확인해 멈춘다.
    // 가상 스레드를 interrupt하면 진행 중인 JDBC 소켓이 닫혀 저장 트랜잭션이 I/O 오류로 끊기므로 interrupt하지 않는다.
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
