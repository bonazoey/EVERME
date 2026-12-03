package com.example.everme.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

class AiTransportCancellationTests {
  // 재시도 대기 중 취소하면 추가 HTTP 요청 없이 종료하고 인터럽트 상태를 유지한다.
  @Test
  @Timeout(10)
  void interruptStopsRetryWait() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    AtomicInteger requests = new AtomicInteger();
    CountDownLatch responded = new CountDownLatch(1);
    server.createContext("/retry", exchange -> {
      requests.incrementAndGet();
      exchange.getResponseHeaders().add("Retry-After", "30");
      exchange.sendResponseHeaders(503, -1);
      exchange.close();
      responded.countDown();
    });
    server.start();
    AiTransport transport = new AiTransport(new ObjectMapper(), "test-key",
        "http://127.0.0.1:" + server.getAddress().getPort());
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicBoolean interrupted = new AtomicBoolean();
    Thread worker = Thread.ofVirtual().unstarted(() -> {
      transport.begin();
      try {
        transport.request("/retry", null);
      } catch (RuntimeException exception) {
        failure.set(exception);
      } finally {
        interrupted.set(Thread.currentThread().isInterrupted());
        transport.end();
      }
    });
    try {
      worker.start();
      assertTrue(responded.await(3, TimeUnit.SECONDS));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
      while (worker.getState() != Thread.State.TIMED_WAITING && System.nanoTime() < deadline) {
        Thread.sleep(10);
      }
      assertEquals(Thread.State.TIMED_WAITING, worker.getState());
      worker.interrupt();
      worker.join(2000);
      assertFalse(worker.isAlive());
      assertNotNull(failure.get());
      assertTrue(interrupted.get());
      assertEquals(1, requests.get());
    } finally {
      worker.interrupt();
      worker.join(2000);
      server.stop(0);
    }
  }
}
