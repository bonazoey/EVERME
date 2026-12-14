// AI가 읽을 필요가 없습니다. 사용하지 않는 보관용 코드입니다(README.md 참고).
package com.example.everme.conversation.support;

import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import lombok.Getter;

// 음성 생성 작업 하나의 취소 상태·사용 중인 소켓·재시도 하위 작업과 결과
@Getter
public class SpeechJob {
    // 필드
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicReference<WebSocket> socket = new AtomicReference<>();
    private final AtomicReference<SpeechJob> child = new AtomicReference<>();
    private final CompletableFuture<byte[]> completed = new CompletableFuture<>();

    // 작업과 하위 재시도를 취소하고 연결된 소켓을 끊는다.
    public void cancel() {
        cancelled.set(true);
        completed.cancel(false);
        SpeechJob attempt = child.get();
        if (attempt != null) {
            attempt.cancel();
        }
        WebSocket connection = socket.get();
        if (connection != null) {
            connection.abort();
        }
    }
}
