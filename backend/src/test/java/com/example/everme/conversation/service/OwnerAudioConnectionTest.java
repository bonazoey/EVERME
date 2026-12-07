package com.example.everme.conversation.service;

import com.example.everme.member.service.EvermeSettingsService;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerAudioConnectionTest {
    private final OwnerAudioService service = new OwnerAudioService(new ObjectMapper(),
        mock(EvermeSettingsService.class), "https://example.test/v1", "test", "test", "test");

    private WebSocket socket() {
        WebSocket socket = mock(WebSocket.class);
        when(socket.sendText(any(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(socket));
        return socket;
    }

    private void complete(OwnerAudioService.AudioListener listener, WebSocket socket, String text) {
        listener.onText(socket, "{\"type\":\"response.output_audio.delta\",\"delta\":\"AAA=\"}", true);
        listener.onText(socket, "{\"type\":\"response.done\",\"response\":{\"status\":\"completed\",\"output\":[{\"content\":[{\"transcript\":\""
            + text + "\"}]}]}}", true);
    }

    @Test
    void reusesSocketWithoutMixingSegmentAudioOrTranscripts() {
        WebSocket socket = socket();
        OwnerAudioService.AudioListener listener = service.new AudioListener("marin");
        listener.onOpen(socket);
        OwnerAudioService.AudioJob first = new OwnerAudioService.AudioJob();
        listener.start(first, "첫 문장.");
        complete(listener, socket, "첫 문장!");
        byte[] firstWav = first.completed.join();
        listener.clearJob();
        OwnerAudioService.AudioJob second = new OwnerAudioService.AudioJob();
        listener.start(second, "AI 두 번째.");
        complete(listener, socket, "ai 두 번째!");
        assertArrayEquals(firstWav, second.completed.join());
        assertEquals(46, firstWav.length);
        verify(socket, times(3)).sendText(any(), eq(true));
        verify(socket, never()).abort();
    }

    @Test
    void rejectsChangedTextAndDoesNotReuseClosedConnection() {
        WebSocket socket = socket();
        OwnerAudioService.AudioListener listener = service.new AudioListener("marin");
        listener.onOpen(socket);
        OwnerAudioService.AudioJob job = new OwnerAudioService.AudioJob();
        listener.start(job, "원문");
        complete(listener, socket, "다른 문장");
        assertTrue(job.completed.isCompletedExceptionally());
        listener.close();
        assertFalse(listener.usable());
        OwnerAudioService.AudioJob next = new OwnerAudioService.AudioJob();
        listener.start(next, "다음 문장");
        assertTrue(next.completed.isCompletedExceptionally());
        verify(socket, times(2)).sendText(any(), eq(true));
    }

    @Test
    void idleErrorsDoNotThrowAndInvalidateConnection() {
        OwnerAudioService.AudioListener listener = service.new AudioListener("marin");
        WebSocket socket = socket();
        listener.onOpen(socket);
        listener.onText(socket, "{\"type\":\"error\"}", true);
        assertFalse(listener.usable());
    }
}
