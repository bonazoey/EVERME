package com.example.everme.conversation.support;

import java.util.concurrent.CompletableFuture;

import lombok.Getter;
import lombok.Setter;

// 생성한 답변 음성 캐시 항목 하나: 생성 결과(진행 중이면 미완료)·생성 시각·바이트 크기
@Getter
public class CachedAudio {
    // 필드
    private final CompletableFuture<byte[]> completed = new CompletableFuture<>();
    private final long createdAt = System.nanoTime();
    // 생성이 끝나기 전에는 0이다. 캐시 용량 계산에 쓴다.
    @Setter
    private int bytes;
}
