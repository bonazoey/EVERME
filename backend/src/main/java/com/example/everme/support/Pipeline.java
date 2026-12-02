package com.example.everme.support;

import com.example.everme.common.RunPolicy;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.example.everme.service.MemberDataService;
import com.example.everme.service.ProfileService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.AnalysisService;

import com.example.everme.ai.AiCallContext;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;
import com.example.everme.dao.RunDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionTemplate;

// 테스트 코드: 자동 생성·분석·저장을 병행한다. migration-test 프로필에서만 등록한다.
@Component
@Profile("!clone-lab & migration-test")
public class Pipeline {
  private final RunDao runDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final ProfileService profiles;
  private final OwnerConversationService conversations;
  private final AnalysisService analysis;

  public Pipeline(RunDao runDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, ProfileService profiles, OwnerConversationService conversations, AnalysisService analysis) {
    this.runDao = runDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.profiles = profiles;
    this.conversations = conversations;
    this.analysis = analysis;
  }

  static final String MODE = RunPolicy.PIPELINE_MODE;


  // DB에 저장된 최신 실행 상태를 조회한다.
  private Map<String, Object> state(String user) {
    return JsonUtils.parseMap(json, runDao.selectLatestRun(user));
  }

  private boolean running(String user, AtomicReference<String> error) {
    return error.get() == null && "running".equals(JsonUtils.text(state(user).get("status")));
  }

  // 세션의 원문과 분석 초안을 조회한다.
  private Long batch(Map<String, Object> state) {
    return Long.valueOf(JsonUtils.text(state.get("batchId")));
  }

  private Map<String, Object> details(String user, Long batch) {
    return JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
  }

  private Map<String, Object> segment(Map<String, Object> details, int number) {
    List<Object> segments = JsonUtils.list(details.get("segments"));
    if (number < 1 || number > segments.size()) {
      return null;
    }
    return JsonUtils.map(segments.get(number - 1));
  }

  // 생성·분석·저장 작업을 실행하고 종료 상태를 정리한다.
  public void execute(String user) {
    AtomicReference<String> error = new AtomicReference<String>();
    Object signal = new Object();
    try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<?> producer = workers.submit(() -> worker(user, error, signal, true));
      Future<?> consumer = workers.submit(() -> worker(user, error, signal, false));
      try {
        producer.get();
        consumer.get();
      } catch (InterruptedException e) {
        workers.shutdownNow();
        Thread.currentThread().interrupt();
        error.compareAndSet(null, "Pipeline interrupted");
      } catch (ExecutionException e) {
        error.compareAndSet(null, "Pipeline worker failed");
      }
    }
    tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = records.lockMember(user);
          Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
          long now = System.currentTimeMillis();
          run.put(
              "wallElapsedMs",
              JsonUtils.longValue(run.get("wallElapsedMs"))
                  + Math.max(0, now - JsonUtils.longValue(run.get("activeSince"), now)));
          run.remove("activeSince");
          run.put(
              "status",
              error.get() != null
                  ? "failed"
                  : JsonUtils.integer(run.get("savedPairs")) >= 1000 ? "completed" : "paused");
          run.put("error", error.get());
          runDao.insertRunState(user, JsonUtils.write(json, run));
          if ("completed".equals(JsonUtils.text(run.get("status")))) {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("profileVersion", ((Number) row.get("profile_version")).longValue());
            snapshot.put("elements", profiles.profile(user));
            runDao.updateRunResult(user, JsonUtils.write(json, snapshot));
          }
        });
  }

  private void worker(String user, AtomicReference<String> error, Object signal, boolean producer) {
    MDC.put("labRunId", JsonUtils.text(state(user).get("runId")));
    try (AiCallContext context =
        new AiCallContext(() -> running(user, error), () -> recordRetry(user))) {
      while (running(user, error)) {
        Map<String, Object> run = state(user);
        Long batch = batch(run);
        boolean worked = false;
        if (producer) {
          if (JsonUtils.integer(run.get("generatedPairs")) >= 1000) {
            return;
          }
          if (reserve(user, error)) {
            MDC.put(
                "labSegment",
                Integer.toString(
                    JsonUtils.integer(JsonUtils.path(state(user), "generationReservation", "from")) / 10
                        + 1));
            conversations.appendAutomatic(user, batch);
            worked = true;
          }
        } else {
          if (JsonUtils.integer(run.get("savedPairs")) >= 1000) {
            return;
          }
          int number = JsonUtils.integer(run.get("savedPairs")) / 10 + 1;
          List<Object> segments = JsonUtils.list(details(user, batch).get("segments"));
          if (segments.size() >= number) {
            Object selected = segments.get(number - 1);
            String phase =
                "generated".equals(JsonUtils.text(JsonUtils.path(selected, "status")))
                    ? "analyzing"
                    : "saving";
            if (admit(user, phase, error)) {
              MDC.put("labSegment", Integer.toString(number));
              if ("analyzing".equals(phase)) {
                analysis.analyzeSegment(user, batch, number);
              } else {
                analysis.saveSegment(user, batch, number);
              }
              worked = true;
            }
          }
        }
        synchronized (signal) {
          signal.notifyAll();
          if (!worked) {
            signal.wait(100);
          }
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      error.compareAndSet(null, "Pipeline interrupted");
    } catch (Exception e) {
      if ("running".equals(JsonUtils.text(state(user).get("status")))) {
        error.compareAndSet(
            null,
            e instanceof ApiException ? e.getMessage() : "자동 실행 단계가 실패했습니다. 같은 구간에서 재개할 수 있습니다.");
      }
    } finally {
      MDC.remove("labRunId");
      MDC.remove("labSegment");
      synchronized (signal) {
        signal.notifyAll();
      }
    }
  }

  private boolean reserve(String user, AtomicReference<String> error) {
    return Boolean.TRUE.equals(
        tx.execute(
            s -> {
              Map<String, Object> row = records.lockMember(user);
              Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
              int generated = JsonUtils.integer(run.get("generatedPairs"));
              if (error.get() != null
                  || !"running".equals(JsonUtils.text(run.get("status")))
                  || generated >= 1000
                  || generated - JsonUtils.integer(run.get("savedPairs")) + 10 > 20) {
                return false;
              }
              Map<String, Object> reservation = JsonUtils.object();
              reservation.put("from", generated + 1);
              reservation.put("to", generated + 10);
              run.put("generationReservation", reservation);
              run.put("generationPhase", "generating");
              run.put("heartbeatAt", System.currentTimeMillis());
              runDao.insertRunState(user, JsonUtils.write(json, run));
              return true;
            }));
  }

  private boolean admit(String user, String phase, AtomicReference<String> error) {
    return Boolean.TRUE.equals(
        tx.execute(
            s -> {
              Map<String, Object> row = records.lockMember(user);
              Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
              if (error.get() != null || !"running".equals(JsonUtils.text(run.get("status")))) {
                return false;
              }
              run.put("analysisPhase", phase);
              run.put("heartbeatAt", System.currentTimeMillis());
              runDao.insertRunState(user, JsonUtils.write(json, run));
              return true;
            }));
  }

  private void recordRetry(String user) {
    tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = records.lockMember(user);
          Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
          run.put("retryCount", JsonUtils.integer(run.get("retryCount")) + 1);
          runDao.insertRunState(user, JsonUtils.write(json, run));
        });
  }
}
