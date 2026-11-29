package com.example.everme.lab.service;

import java.util.Map;
import com.example.everme.lab.entity.Sessions;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;

import jakarta.annotation.PreDestroy;

/** 자동 실행 체크포인트를 runs에 보존하고 서버 재시작 후 같은 구간에서 복구한다. */
@Service
@Profile("clone-lab")
public class LabRunService {
  public Map<String, Object> start(Long ownerId, Sessions session) {
    return start(ownerId, session.getTopic(), false);
  }
  // ##### 필드 #####
  private final LabService lab;
  private final LabPipeline pipeline;
  private final Set<Long> active = ConcurrentHashMap.newKeySet();
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  // ##### 생성자 #####
  public LabRunService(LabService lab, LabPipeline pipeline) {
    this.lab = lab;
    this.pipeline = pipeline;
  }

  // ##### 서버 재시작 후 실행 상태를 복구하는 메소드 #####
  public void recoverInterrupted() {
    for (Long user : lab.labDao.selectAllInterruptedUsers()) {
      lab.tx.executeWithoutResult(
          s -> {
            Map<String, Object> row = lab.records.lockUser(user);
            Map<String, Object> state = LabJson.parseMap(lab.json, row.get("run_state"));
            if (LabPipeline.MODE.equals(LabJson.text(state.get("mode")))
                && state.containsKey("activeSince")) {
              state.put(
                  "wallElapsedMs",
                  LabJson.longValue(state.get("wallElapsedMs"))
                      + Math.max(
                          0,
                          LabJson.longValue(state.get("heartbeatAt"))
                              - LabJson.longValue(state.get("activeSince"))));
              state.remove("activeSince");
            }
            state.put("status", "paused");
            state.put("error", "서버가 재시작되었습니다. 재개하면 현재 배치부터 이어집니다.");
            lab.labDao.insertRunState(user, LabJson.write(lab.json, state));
          });
    }
  }

  // ##### 자동 실행 상태를 조회하는 메소드 #####
  public Map<String, Object> state(Long user) {
    Map<String, Object> state = LabJson.parseMap(lab.json, lab.records.requireUser(user).get("run_state"));
    if (LabPipeline.MODE.equals(LabJson.text(state.get("mode")))
        && state.containsKey("activeSince")) {
      state.put(
          "wallElapsedMs",
          LabJson.longValue(state.get("wallElapsedMs"))
              + Math.max(
                  0, System.currentTimeMillis() - LabJson.longValue(state.get("activeSince"))));
    }
    return state;
  }

  // ##### 실행 또는 대화를 시작하는 메소드 #####
  public synchronized Map<String, Object> start(Long user, String topic, boolean resume) {
    if (active.contains(user)) {
      throw LabException.conflict("이미 자동 실행 중입니다.");
    }
    lab.tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = lab.records.lockUser(user);
          if (row == null) {
            throw new LabException(404, "테스트 사용자를 찾을 수 없습니다.");
          }
          Map<String, Object> old = LabJson.parseMap(lab.json, row.get("run_state"));
          String oldStatus = LabJson.text(old.get("status"));
          Map<String, Object> state;
          if (Set.of("running", "stopping").contains(oldStatus)) {
            throw LabException.conflict("이미 자동 실행 중입니다.");
          }
          if (resume) {
            if (!Set.of("paused", "failed").contains(oldStatus)) {
              throw LabException.conflict("재개할 실행이 없습니다.");
            }
            state = LabJson.copy(old);
          } else {
            if (Set.of("paused", "failed").contains(oldStatus)) {
              throw LabException.conflict("이전 실행을 먼저 재개해 주세요. 새 실험은 다른 테스트 사용자를 만드세요.");
            }
            LabValidation.text(topic, 1000, "주제");
            state = new LinkedHashMap<>();
            state.put("runId", lab.records.nextId("runs", "run_id").toString());
            state.put("topic", topic);
            state.put("targetPairs", 1000);
            state.put("mode", LabPipeline.MODE);
            state.put("config", lab.config());
            state.put("generationPhase", "waiting");
            state.put("analysisPhase", "waiting");
            state.put("generatedPairs", 0);
            state.put("analyzedPairs", 0);
            state.put("savedPairs", 0);
            state.put("wallElapsedMs", 0);
            state.put("llmElapsedMs", 0);
            state.put("cachedTokens", 0);
            state.put("retryCount", 0);
            Long batch = lab.records.nextId("sessions", "session_id");
            state.put("batchId", batch.toString());
            lab.labDao.insertOwnerSession(batch, user, topic);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("segments", LabJson.array());
            details.put("processedSourceIds", LabJson.array());
            lab.labDao.updateSessionAnalysis(batch, LabJson.write(lab.json, details));
            state.put("completedBatches", 0);
            state.put("inputTokens", 0);
            state.put("outputTokens", 0);
            state.put("elapsedMs", 0);
          }
          if (LabPipeline.MODE.equals(LabJson.text(state.get("mode")))) {
            state.put("activeSince", System.currentTimeMillis());
            state.put("heartbeatAt", System.currentTimeMillis());
          }
          state.put("status", "running");
          state.put("error", null);
          lab.labDao.insertRunState(user, LabJson.write(lab.json, state));
        });
    active.add(user);
    executor.submit(() -> execute(user));
    return state(user);
  }

  // ##### 현재 작업 후 중단을 요청하는 메소드 #####
  public Map<String, Object> stop(Long user) {
    lab.tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = lab.records.lockUser(user);
          if (row == null) {
            throw new LabException(404, "사용자를 찾을 수 없습니다.");
          }
          Map<String, Object> state = LabJson.parseMap(lab.json, row.get("run_state"));
          if ("running".equals(LabJson.text(state.get("status")))) {
            state.put("status", "stopping");
          }
          lab.labDao.insertRunState(user, LabJson.write(lab.json, state));
        });
    return state(user);
  }

  // ##### 생성과 분석 작업을 병행 실행하는 메소드 #####
  private void execute(Long user) {
    try {
      pipeline.execute(user);
    } finally {
      active.remove(user);
    }
  }

  @PreDestroy
  public void close() {
    executor.shutdownNow();
  }
}
