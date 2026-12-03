package com.example.everme.service;

import com.example.everme.entity.SessionMessages;
import com.example.everme.exception.ApiException;
import com.example.everme.support.OwnerStreamEvents;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerConversationStreamServiceTests {
  @Test
  void serviceOwnsDuplicateRequestDetectionAndCancellationAuthorization() throws Exception {
    OwnerDialogueService dialogue = mock(OwnerDialogueService.class);
    OwnerAudioService audio = mock(OwnerAudioService.class);
    OwnerConversationStreamService service = new OwnerConversationStreamService(dialogue, audio);
    OwnerStreamEvents events = mock(OwnerStreamEvents.class);
    CountDownLatch entered = new CountDownLatch(1), completed = new CountDownLatch(1);
    when(dialogue.message(eq("owner"), any(SessionMessages.class), isNull(), any(), any()))
        .thenAnswer(invocation -> {
          BooleanSupplier cancelled = invocation.getArgument(4);
          entered.countDown();
          try { new CountDownLatch(1).await(); }
          catch (InterruptedException failure) { assertTrue(cancelled.getAsBoolean()); }
          throw new CancellationException();
        });
    doAnswer(invocation -> { completed.countDown(); return null; }).when(events).complete();
    UUID requestId = UUID.randomUUID();
    service.start("owner", requestId, new SessionMessages(), null, false, events);
    try {
      assertTrue(entered.await(5, TimeUnit.SECONDS));
      assertEquals(409, assertThrows(ApiException.class, () -> service.start("other", requestId,
          new SessionMessages(), null, false, events)).status());
      assertFalse(service.stop("other", requestId));
      assertTrue(service.stop("owner", requestId));
      assertTrue(completed.await(5, TimeUnit.SECONDS));
      verify(events, never()).done(anyMap());
      verify(events, never()).failed(anyString());
    } finally { service.stop("owner", requestId); }
  }
}
