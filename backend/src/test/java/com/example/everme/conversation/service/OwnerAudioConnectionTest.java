package com.example.everme.conversation.service;

import com.example.everme.conversation.support.AudioJob;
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
        AudioJob first = new AudioJob();
        listener.start(first, "첫 문장.");
        complete(listener, socket, "첫 문장!");
        byte[] firstWav = first.getCompleted().join();
        listener.clearJob();
        AudioJob second = new AudioJob();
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
        AudioJob job = new AudioJob();
        listener.start(job, "원문");
        complete(listener, socket, "다른 문장");
        assertTrue(job.getCompleted().isCompletedExceptionally());
        listener.close();
        assertFalse(listener.usable());
        AudioJob next = new AudioJob();
        listener.start(next, "다음 문장");
        assertTrue(next.getCompleted().isCompletedExceptionally());
        verify(socket, times(2)).sendText(any(), eq(true));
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
