package com.example.everme.lab.support;

import com.example.everme.lab.common.LabRunPolicy;

import com.example.everme.lab.service.LabMemberService;
import com.example.everme.lab.service.LabProfileService;
import com.example.everme.lab.service.LabOwnerConversationService;
import com.example.everme.lab.service.LabAnalysisService;

import com.example.everme.lab.ai.LabCallContext;
import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.dao.LabRunDao;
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
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// 자동 실행 서비스 내부에서 생성 작업과 분석·저장 작업을 병행한다.
@Component
@Profile("clone-lab")
public class LabPipeline {
  private final LabRunDao labRunDao;
  private final LabMemberService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final LabProfileService profiles;
  private final LabOwnerConversationService conversations;
  private final LabAnalysisService analysis;

  public LabPipeline(LabRunDao labRunDao, LabMemberService records, ObjectMapper json, TransactionTemplate tx, LabProfileService profiles, LabOwnerConversationService conversations, LabAnalysisService analysis) {
    this.labRunDao = labRunDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.profiles = profiles;
    this.conversations = conversations;
    this.analysis = analysis;
  }

  static final String MODE = LabRunPolicy.PIPELINE_MODE;


  // DB에 저장된 최신 실행 상태를 조회한다.
  private Map<String, Object> state(String user) {
    return LabJson.parseMap(json, labRunDao.selectLatestRun(user));
  }

  private boolean running(String user, AtomicReference<String> error) {
    return error.get() == null && "running".equals(LabJson.text(state(user).get("status")));
  }

  // 세션의 원문과 분석 초안을 조회한다.
  private Long batch(Map<String, Object> state) {
    return Long.valueOf(LabJson.text(state.get("batchId")));
  }

  private Map<String, Object> details(String user, Long batch) {
    return LabJson.parseMap(json, records.requireBatch(user, batch).get("analysis"));
  }

  private Map<String, Object> segment(Map<String, Object> details, int number) {
    List<Object> segments = LabJson.list(details.get("segments"));
    if (number < 1 || number > segments.size()) {
      return null;
    }
    return LabJson.map(segments.get(number - 1));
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
          Map<String, Object> run = LabJson.parseMap(json, labRunDao.selectLatestRun(user));
          long now = System.currentTimeMillis();
          run.put(
              "wallElapsedMs",
              LabJson.longValue(run.get("wallElapsedMs"))
                  + Math.max(0, now - LabJson.longValue(run.get("activeSince"), now)));
          run.remove("activeSince");
          run.put(
              "status",
              error.get() != null
                  ? "failed"
                  : LabJson.integer(run.get("savedPairs")) >= 1000 ? "completed" : "paused");
          run.put("error", error.get());
          labRunDao.insertRunState(user, LabJson.write(json, run));
          if ("completed".equals(LabJson.text(run.get("status")))) {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("profileVersion", ((Number) row.get("profile_version")).longValue());
            snapshot.put("elements", profiles.profile(user));
            labRunDao.updateRunResult(user, LabJson.write(json, snapshot));
          }
        });
  }

  private void worker(String user, AtomicReference<String> error, Object signal, boolean producer) {
    MDC.put("labRunId", LabJson.text(state(user).get("runId")));
    try (LabCallContext context =
        new LabCallContext(() -> running(user, error), () -> recordRetry(user))) {
      while (running(user, error)) {
        Map<String, Object> run = state(user);
        Long batch = batch(run);
        boolean worked = false;
        if (producer) {
          if (LabJson.integer(run.get("generatedPairs")) >= 1000) {
            return;
          }
          if (reserve(user, error)) {
            MDC.put(
                "labSegment",
                Integer.toString(
                    LabJson.integer(LabJson.path(state(user), "generationReservation", "from")) / 10
                        + 1));
            conversations.appendAutomatic(user, batch);
            worked = true;
          }
        } else {
          if (LabJson.integer(run.get("savedPairs")) >= 1000) {
            return;
          }
          int number = LabJson.integer(run.get("savedPairs")) / 10 + 1;
          List<Object> segments = LabJson.list(details(user, batch).get("segments"));
          if (segments.size() >= number) {
            Object selected = segments.get(number - 1);
            String phase =
                "generated".equals(LabJson.text(LabJson.path(selected, "status")))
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
      if ("running".equals(LabJson.text(state(user).get("status")))) {
        error.compareAndSet(
            null,
            e instanceof LabException ? e.getMessage() : "자동 실행 단계가 실패했습니다. 같은 구간에서 재개할 수 있습니다.");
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
              Map<String, Object> run = LabJson.parseMap(json, labRunDao.selectLatestRun(user));
              int generated = LabJson.integer(run.get("generatedPairs"));
              if (error.get() != null
                  || !"running".equals(LabJson.text(run.get("status")))
                  || generated >= 1000
                  || generated - LabJson.integer(run.get("savedPairs")) + 10 > 20) {
                return false;
              }
              Map<String, Object> reservation = LabJson.object();
              reservation.put("from", generated + 1);
              reservation.put("to", generated + 10);
              run.put("generationReservation", reservation);
              run.put("generationPhase", "generating");
              run.put("heartbeatAt", System.currentTimeMillis());
              labRunDao.insertRunState(user, LabJson.write(json, run));
              return true;
            }));
  }

  private boolean admit(String user, String phase, AtomicReference<String> error) {
    return Boolean.TRUE.equals(
        tx.execute(
            s -> {
              Map<String, Object> row = records.lockMember(user);
              Map<String, Object> run = LabJson.parseMap(json, labRunDao.selectLatestRun(user));
              if (error.get() != null || !"running".equals(LabJson.text(run.get("status")))) {
                return false;
              }
              run.put("analysisPhase", phase);
              run.put("heartbeatAt", System.currentTimeMillis());
              labRunDao.insertRunState(user, LabJson.write(json, run));
              return true;
            }));
  }

  private void recordRetry(String user) {
    tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = records.lockMember(user);
          Map<String, Object> run = LabJson.parseMap(json, labRunDao.selectLatestRun(user));
          run.put("retryCount", LabJson.integer(run.get("retryCount")) + 1);
          labRunDao.insertRunState(user, LabJson.write(json, run));
        });
  }
}
