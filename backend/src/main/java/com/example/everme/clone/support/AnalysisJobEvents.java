package com.example.everme.clone.support;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// 분석·평가 진행 상황을 받을 화면의 연결을 작업별로 보관하고 알림을 보낸다.
@Component
public class AnalysisJobEvents {
    private final Map<Long, Set<Subscription>> subscribers = new ConcurrentHashMap<>();
    private volatile boolean stopping;

    // 화면 하나의 연결과 마지막으로 보낸 상태, 연결 종료 여부를 보관한다.
    private static final class Subscription {
        private final SseEmitter emitter = new SseEmitter(0L);
        // 연결마다 한 번에 하나씩 보내고, 밀린 알림은 최대 64개까지만 보관한다.
        private final ThreadPoolExecutor sender = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(64), Thread.ofVirtual().name("analysis-sse-", 0).factory());
        private Map<String, Object> previous;
        private boolean closed;
    }

    // 화면 연결을 먼저 등록하고 현재 진행 상황을 보내, 연결하는 사이의 변경도 받을 수 있게 한다.
    public SseEmitter subscribe(Long jobId, Supplier<Map<String, Object>> initialState) {
        Subscription subscription = new Subscription();
        Runnable remove = () -> remove(jobId, subscription);
        subscription.emitter.onCompletion(remove);
        subscription.emitter.onTimeout(remove);
        subscription.emitter.onError(failure -> remove.run());
        synchronized (subscription) {
            synchronized (subscribers) {
                if (stopping) {
                    subscription.sender.shutdownNow();
                    throw new IllegalStateException("서버가 종료 중입니다.");
                }
                subscribers.compute(jobId, (id, group) -> {
                    if (group == null) group = ConcurrentHashMap.newKeySet();
                    group.add(subscription);
                    return group;
                });
            }
            try {
                send(jobId, subscription, initialState.get());
            } catch (RuntimeException failure) {
                fail(jobId, subscription, failure);
                throw failure;
            }
        }
        return subscription.emitter;
    }

    // 이 작업의 진행 상황을 기다리는 화면이 있는지 확인한다.
    public boolean hasSubscribers(Long jobId) {
        return subscribers.containsKey(jobId);
    }

    // 해당 작업에 연결된 모든 화면에 새 진행 상황을 보낸다.
    public void publish(Long jobId, Map<String, Object> state) {
        Set<Subscription> group = subscribers.get(jobId);
        if (group == null) return;
        for (Subscription subscription : group)
            enqueue(jobId, subscription, () -> send(jobId, subscription, state));
    }

    // 연결별 전송 순서는 지키되, 느린 연결 때문에 다른 화면의 알림을 기다리게 하지 않는다.
    private void enqueue(Long jobId, Subscription subscription, Runnable action) {
        if (stopping || subscription.sender.isShutdown()) return;
        try {
            subscription.sender.execute(action);
        } catch (RejectedExecutionException failure) {
            // 알림이 계속 밀리는 연결은 닫아 재접속 시 최신 상태를 받게 한다.
            if (!subscription.sender.isShutdown()) {
                subscription.sender.shutdownNow();
                Thread.ofVirtual().name("analysis-sse-close").start(() -> fail(jobId, subscription, failure));
            }
        }
    }

    // 한 화면에 상태를 보내되 중복·오래된 상태는 건너뛰고, 작업이 끝나면 연결을 닫는다.
    private void send(Long jobId, Subscription subscription, Map<String, Object> state) {
        synchronized (subscription) {
            if (subscription.closed) return;
            try {
                long revision = Long.parseLong(state.get("revision").toString());
                if (subscription.previous != null && (state.equals(subscription.previous)
                        || revision < Long.parseLong(subscription.previous.get("revision").toString()))) return;
                boolean terminal = !"running".equals(state.get("status"));
                subscription.emitter.send(SseEmitter.event().name(terminal ? "done" : "progress").data(state));
                subscription.previous = state;
                if (terminal) {
                    complete(jobId, subscription);
                }
            } catch (Exception failure) {
                fail(jobId, subscription, failure);
            }
        }
    }

    // 끝난 화면 연결을 목록에서 빼고, 마지막 연결이었다면 작업 번호도 목록에서 지운다.
    private void remove(Long jobId, Subscription subscription) {
        synchronized (subscription) {
            subscription.closed = true;
            subscription.sender.shutdownNow();
            subscribers.computeIfPresent(jobId, (id, group) -> {
                group.remove(subscription);
                return group.isEmpty() ? null : group;
            });
        }
    }

    // 전송에 실패한 연결을 목록에서 지우고 오류와 함께 닫는다.
    private void fail(Long jobId, Subscription subscription, Throwable failure) {
        synchronized (subscription) {
            if (subscription.closed) return;
            remove(jobId, subscription);
            subscription.emitter.completeWithError(failure);
        }
    }

    // 연결 제거와 정상 종료가 다른 전송 사이에 끼어들지 않도록 함께 처리한다.
    private void complete(Long jobId, Subscription subscription) {
        synchronized (subscription) {
            if (subscription.closed) return;
            remove(jobId, subscription);
            subscription.emitter.complete();
        }
    }

    // 15초마다 연결 유지 신호를 보내 조용한 동안에도 연결이 끊기지 않게 한다. DB는 조회하지 않는다.
    @Scheduled(fixedDelay = 15000)
    public void keepAlive() {
        subscribers.forEach((jobId, group) -> {
            for (Subscription subscription : group) {
                enqueue(jobId, subscription, () -> heartbeat(jobId, subscription));
            }
        });
    }

    // 다른 진행 알림과 같은 순서로 연결 유지 신호를 보낸다.
    private void heartbeat(Long jobId, Subscription subscription) {
        synchronized (subscription) {
            if (subscription.closed) return;
            try {
                subscription.emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (Exception failure) {
                fail(jobId, subscription, failure);
            }
        }
    }

    // 서버가 종료될 때 남아 있는 화면 연결을 모두 정리한다.
    @PreDestroy
    public void close() {
        synchronized (subscribers) {
            stopping = true;
        }
        subscribers.forEach((jobId, group) -> {
            for (Subscription subscription : group) subscription.sender.shutdownNow();
        });
        subscribers.forEach((jobId, group) -> {
            for (Subscription subscription : group) {
                complete(jobId, subscription);
            }
        });
    }
}
