// AI가 읽을 필요가 없습니다. 사용하지 않는 보관용 코드입니다(README.md 참고).
package com.example.everme.conversation.service;

import com.example.everme.conversation.support.SpeechJob;
import com.example.everme.conversation.support.AudioListener;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

class OwnerAudioConnectionTest {
    private final ObjectMapper json = new ObjectMapper();

    private WebSocket socket() {
        WebSocket socket = mock(WebSocket.class);
        when(socket.sendText(any(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(socket));
        return socket;
    }

    private void complete(AudioListener listener, WebSocket socket, String text) {
        listener.onText(socket, "{\"type\":\"response.output_audio.delta\",\"delta\":\"AAA=\"}", true);
        listener.onText(socket, "{\"type\":\"response.done\",\"response\":{\"status\":\"completed\",\"output\":[{\"content\":[{\"transcript\":\""
            + text + "\"}]}]}}", true);
    }

    @Test
    void reusesSocketWithoutMixingSegmentAudioOrTranscripts() {
        WebSocket socket = socket();
        AudioListener listener = new AudioListener(json, "marin");
        listener.onOpen(socket);
        SpeechJob first = new SpeechJob();
        listener.start(first, "첫 문장.");
        complete(listener, socket, "첫 문장!");
        byte[] firstWav = first.getCompleted().join();
        listener.clearJob();
        SpeechJob second = new SpeechJob();
        listener.start(second, "AI 두 번째.");
        complete(listener, socket, "ai 두 번째!");
        assertArrayEquals(firstWav, second.getCompleted().join());
        assertEquals(46, firstWav.length);
        verify(socket, times(3)).sendText(any(), eq(true));
        verify(socket, never()).abort();
    }

    @Test
    void rejectsChangedTextAndDoesNotReuseClosedConnection() {
        WebSocket socket = socket();
        AudioListener listener = new AudioListener(json, "marin");
        listener.onOpen(socket);
        SpeechJob job = new SpeechJob();
        listener.start(job, "원문");
        complete(listener, socket, "다른 문장");
        assertTrue(job.getCompleted().isCompletedExceptionally());
        listener.close();
        assertFalse(listener.usable());
        SpeechJob next = new SpeechJob();
        listener.start(next, "다음 문장");
        assertTrue(next.getCompleted().isCompletedExceptionally());
        verify(socket, times(2)).sendText(any(), eq(true));
    }

    @Test
    void allowsSpokenNotationButRejectsAddedSentence() {
        assertTrue(AudioListener.matchesAnswer("오늘 3시에 만나요 😊", "오늘 세 시에 만나요."));
        assertTrue(AudioListener.matchesAnswer("정확도는 20%예요.", "정확도는 이십 퍼센트예요."));
        assertTrue(AudioListener.matchesAnswer("AI 분석은 2026년에 끝나요.", "에이아이 분석은 이천이십육 년에 끝나요."));
        assertFalse(AudioListener.matchesAnswer("오늘 3시에 만나요.", "오늘 3시에 만나요. 더 궁금한 점 있으세요?"));
        assertFalse(AudioListener.matchesAnswer("좋아요.", "싫어요."));
    }

    @Test
    void idleErrorsDoNotThrowAndInvalidateConnection() {
        AudioListener listener = new AudioListener(json, "marin");
        WebSocket socket = socket();
        listener.onOpen(socket);
        listener.onText(socket, "{\"type\":\"error\"}", true);
        assertFalse(listener.usable());
    }
}
