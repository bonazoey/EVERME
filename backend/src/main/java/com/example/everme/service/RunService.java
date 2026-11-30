package com.example.everme.service;

import com.example.everme.support.Pipeline;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.RunPolicy;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.RunDao;
import com.example.everme.entity.Sessions;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 자동 실행 시작·중단·재개·복구와 실행 자원을 관리한다.
@Service
@Profile("!clone-lab & migration-test")
// 테스트 코드: 1000쌍 자동 실행·중단·재개를 제공한다. migration-test 프로필에서만 사용한다.
public class RunService {
  private final Ai ai;
  private final SessionDao sessionDao;
  private final RunDao runDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Pipeline pipeline;
  private final Set<String> active = ConcurrentHashMap.newKeySet();
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  public RunService(SessionDao sessionDao, RunDao runDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Pipeline pipeline, Ai ai) {
    this.ai = ai;
    this.sessionDao = sessionDao;
    this.runDao = runDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.pipeline = pipeline;
  }



  // 요청 범위와 현재 상태를 확인하고 작업 또는 대화 세션을 시작한다.
  public Map<String, Object> start(String ownerEmail, Sessions session) {
    return start(ownerEmail, session.getTopic(), false);
  }

  // 서버 종료로 중단된 실행의 체크포인트를 복구해 재개 가능 상태로 바꾼다.
  public void recoverInterrupted() {
    for (String user : runDao.selectAllInterruptedMembers()) {
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> row = records.lockMember(user);
            Map<String, Object> state = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
            if (RunPolicy.PIPELINE_MODE.equals(JsonUtils.text(state.get("mode")))
                && state.containsKey("activeSince")) {
              state.put(
                  "wallElapsedMs",
                  JsonUtils.longValue(state.get("wallElapsedMs"))
                      + Math.max(
                          0,
                          JsonUtils.longValue(state.get("heartbeatAt"))
                              - JsonUtils.longValue(state.get("activeSince"))));
              state.remove("activeSince");
            }
            state.put("status", "paused");
            state.put("error", "서버가 재시작되었습니다. 재개하면 현재 배치부터 이어집니다.");
            runDao.insertRunState(user, JsonUtils.write(json, state));
          });
    }
  }

  // DB에 저장된 최신 실행 상태를 조회한다.
  public Map<String, Object> state(String user) {
    records.requireMember(user);
    Map<String, Object> state = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
    if (RunPolicy.PIPELINE_MODE.equals(JsonUtils.text(state.get("mode")))
        && state.containsKey("activeSince")) {
      state.put(
          "wallElapsedMs",
          JsonUtils.longValue(state.get("wallElapsedMs"))
              + Math.max(
                  0, System.currentTimeMillis() - JsonUtils.longValue(state.get("activeSince"))));
    }
    return state;
  }

  // 요청 범위와 현재 상태를 확인하고 작업 또는 대화 세션을 시작한다.
  public synchronized Map<String, Object> start(String user, String topic, boolean resume) {
    if (active.contains(user)) {
      throw ApiException.conflict("이미 자동 실행 중입니다.");
    }
    tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = records.lockMember(user);
          if (row == null) {
            throw new ApiException(404, "테스트 사용자를 찾을 수 없습니다.");
          }
          Map<String, Object> old = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
          String oldStatus = JsonUtils.text(old.get("status"));
          Map<String, Object> state;
          if (Set.of("running", "stopping").contains(oldStatus)) {
            throw ApiException.conflict("이미 자동 실행 중입니다.");
          }
          if (resume) {
            if (!Set.of("paused", "failed").contains(oldStatus)) {
              throw ApiException.conflict("재개할 실행이 없습니다.");
            }
            state = JsonUtils.copy(old);
          } else {
            if (Set.of("paused", "failed").contains(oldStatus)) {
              throw ApiException.conflict("이전 실행을 먼저 재개해 주세요. 새 실험은 다른 테스트 사용자를 만드세요.");
            }
            Validation.text(topic, 1000, "주제");
            state = new LinkedHashMap<>();
            state.put("runId", records.nextId("runs", "run_id").toString());
            state.put("topic", topic);
            state.put("targetPairs", 1000);
            state.put("mode", RunPolicy.PIPELINE_MODE);
            state.put("config", ai.models());
            state.put("generationPhase", "waiting");
            state.put("analysisPhase", "waiting");
            state.put("generatedPairs", 0);
            state.put("analyzedPairs", 0);
            state.put("savedPairs", 0);
            state.put("wallElapsedMs", 0);
            state.put("llmElapsedMs", 0);
            state.put("cachedTokens", 0);
            state.put("retryCount", 0);
            Long batch = records.nextId("sessions", "session_id");
            state.put("batchId", batch.toString());
            sessionDao.insertOwnerSession(batch, user, topic);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("segments", JsonUtils.array());
            details.put("processedSourceIds", JsonUtils.array());
            sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, details));
            state.put("completedBatches", 0);
            state.put("inputTokens", 0);
            state.put("outputTokens", 0);
            state.put("elapsedMs", 0);
          }
          if (RunPolicy.PIPELINE_MODE.equals(JsonUtils.text(state.get("mode")))) {
            state.put("activeSince", System.currentTimeMillis());
            state.put("heartbeatAt", System.currentTimeMillis());
          }
          state.put("status", "running");
          state.put("error", null);
          runDao.insertRunState(user, JsonUtils.write(json, state));
        });
    active.add(user);
    executor.submit(() -> execute(user));
    return state(user);
  }

  // 현재 진행 중인 작업을 보존하고 다음 작업 시작을 중단하도록 요청한다.
  public Map<String, Object> stop(String user) {
    tx.executeWithoutResult(
        s -> {
          Map<String, Object> row = records.lockMember(user);
          if (row == null) {
            throw new ApiException(404, "사용자를 찾을 수 없습니다.");
          }
          Map<String, Object> state = JsonUtils.parseMap(json, runDao.selectLatestRun(user));
          if ("running".equals(JsonUtils.text(state.get("status")))) {
            state.put("status", "stopping");
          }
          runDao.insertRunState(user, JsonUtils.write(json, state));
        });
    return state(user);
  }

  // 생성·분석·저장 작업을 실행하고 종료 상태를 정리한다.
  private void execute(String user) {
    try {
      pipeline.execute(user);
    } finally {
      active.remove(user);
    }
  }

  @PreDestroy
  // 서버 종료 시 자동 실행의 작업 자원을 정리한다.
  public void close() {
    executor.shutdownNow();
  }
}
