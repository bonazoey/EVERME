package com.example.everme.service;

import org.springframework.dao.DuplicateKeyException;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;
import com.example.everme.support.RequestedMemories;

import com.example.everme.ai.Ai;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.SqlIdentifiers;
import com.example.everme.common.AiUsage;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.Member;
import com.example.everme.exception.ApiException;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;

// 대화 처리용 회원 조회·존재 확인·잠금을 담당한다. 인증은 기존 MemberService가 담당한다.
@Service
public class MemberDataService {
  private final MemberDao memberDao;
  private final SessionDao sessionDao;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final ProfileService profiles;
  private final ThreadPoolExecutor memoryMerges = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
      new ArrayBlockingQueue<>(100), task -> {
        Thread thread = new Thread(task, "requested-memory-merge");
        thread.setDaemon(true);
        return thread;
      });

  public MemberDataService(MemberDao memberDao, SessionDao sessionDao, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, ProfileService profiles) {
    this.memberDao = memberDao;
    this.sessionDao = sessionDao;
    this.json = json;
    this.tx = tx;
    this.catalog = catalog;
    this.schemas = schemas;
    this.ai = ai;
    this.profiles = profiles;
  }

  // 사용자 존재를 확인하고 없으면 조회 오류를 발생시킨다.
  public Map<String, Object> requireMember(String email) {
    Map<String, Object> row = memberDao.selectMember(email);
    if (row == null) {
      throw new ApiException(404, "회원을 찾을 수 없습니다.");
    }
    return row;
  }

  // 명시적으로 기억하도록 요청한 내용을 원본 메시지와 함께 저장한다.
  public void updateRequestedMemory(String email, Long messageId, String memory, String level) {
    tx.executeWithoutResult(status -> {
      String stored = memberDao.selectRequestedMemoriesForUpdate(email);
      if (stored == null) throw new ApiException(404, "회원을 찾을 수 없습니다.");
      try {
        List<Map<String, Object>> existing = json.readValue(stored,
            new TypeReference<List<Map<String, Object>>>() {});
        var restored = restoreMemorySources(email, existing);
        var updated = RequestedMemories.update(restored, messageId, memory, level);
        memberDao.updateRequestedMemories(email, JsonUtils.write(json, updated));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
          TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() { enqueueMemoryMerge(email); }
          });
        } else {
          enqueueMemoryMerge(email);
        }
      } catch (JsonProcessingException exception) {
        throw ApiException.invalid("저장된 기억을 읽지 못했습니다.");
      }
    });
  }

  private List<Map<String, Object>> restoreMemorySources(String email, List<Map<String, Object>> memories) {
    List<String> ids = RequestedMemories.sourceIds(memories);
    if (ids.isEmpty()) return List.of();
    return RequestedMemories.restore(memories, memberDao.selectRequestedMemorySources(email, ids));
  }

  private void enqueueMemoryMerge(String email) {
    try { memoryMerges.execute(() -> mergeRequestedMemories(email)); }
    catch (RejectedExecutionException exception) {
      LoggerFactory.getLogger(MemberDataService.class).warn("requested_memory_merge_queue_full");
    }
  }

  // LLM 호출 중 DB 잠금을 잡지 않고, 그 사이 수정·삭제되었으면 이전 판단을 저장하지 않는다.
  void mergeRequestedMemories(String email) {
    try {
      String snapshot = memberDao.selectRequestedMemories(email);
      if (snapshot == null) return;
      List<Map<String, Object>> existing = json.readValue(snapshot, new TypeReference<List<Map<String, Object>>>() {});
      var sources = restoreMemorySources(email, existing);
      if (sources.isEmpty() || sources.size() > 100) return;
      String basicSnapshot = memberDao.selectMemoryBasicFacts(email);
      if (basicSnapshot == null) return;
      Map<String, Object> basicFacts = json.readValue(basicSnapshot, new TypeReference<Map<String, Object>>() {});
      Result result = ai.structured("summary", Prompts.REQUESTED_MEMORY_MERGE,
          Map.of("sources", sources, "basicFacts", basicFacts), schemas.requestedMemoryMerge());
      var merged = RequestedMemories.consolidate(sources, result.data());
      String overview = JsonUtils.text(result.data().get("overview")).strip();
      Validation.text(overview, 500, "기억 개요");
      if (!(result.data().get("overviewSourceMessageIds") instanceof List<?> overviewIds))
        throw ApiException.invalid("기억 개요의 출처가 필요합니다.");
      for (Object id : overviewIds) {
        boolean allowed = false;
        for (Map<String, Object> source : sources) {
          if (source.get("sourceMessageId").equals(id)
              && List.of("L1", "L2").contains(source.get("level"))) allowed = true;
        }
        if (!allowed) throw ApiException.invalid("기억 개요에 허용되지 않은 출처가 있습니다.");
      }
      tx.executeWithoutResult(status -> {
        String latest = memberDao.selectRequestedMemoriesForUpdate(email);
        if (snapshot.equals(latest) && basicSnapshot.equals(memberDao.selectMemoryBasicFacts(email))
            && sources.equals(restoreMemorySources(email, existing))) {
          memberDao.updateMemoryInformation(email, JsonUtils.write(json, merged), overview, "L2");
        }
      });
    } catch (RuntimeException | JsonProcessingException exception) {
      LoggerFactory.getLogger(MemberDataService.class).warn("requested_memory_merge_failed type={}",
          exception.getClass().getSimpleName());
    }
  }

  @PreDestroy
  public void closeMemoryMerges() { memoryMerges.shutdownNow(); }

  // 음성 응답에 사용할 회원의 음성 코드를 조회한다.
  public String voiceCode(String email) {
    Map<String, Object> settings = memberDao.selectSettings(email);
    return settings == null ? "marin" : (String) settings.getOrDefault("voice", "marin");
  }

  // 후속 저장이 사용할 사용자 행 잠금을 획득한다.
  public Map<String, Object> lockMember(String email) {
    return memberDao.selectMemberForUpdate(email);
  }

  // 선택한 소유자의 사용자 대화 세션인지 확인한다.
  public Map<String, Object> requireBatch(String user, Long batch) {
    Map<String, Object> row = sessionDao.selectOwnerSession(user, batch);
    if (row == null) {
      throw new ApiException(404, "대화 배치를 찾을 수 없습니다.");
    }
    return row;
  }

  // 허용된 테이블·컬럼인지 확인하고 다음 시퀀스 값을 조회한다.
  public Long nextId(String table, String column) {
    SqlIdentifiers.sequence(table, column);
    return memberDao.selectNextSerialValue("public", table, column);
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MemberCreation {
    private Member member;
    private Map<String, Object> metrics;

    public Map<String, Object> metrics() {
      return metrics;
    }
}

  // 테스트 사용자 선택 목록을 조회한다.
  public List<QueryResponse.Member> members() {
    return memberDao.selectAllMembers().stream().map(QueryResponse.Member::from).toList();
  }

  // 테스트 코드: 합성 인물을 생성한다. 실제 회원가입은 MemberService.signup을 사용한다.
  public MemberCreation createMember(Member user, String seed) {
    Map<String, Object> result = createMember(user.getEmail(), user.getName(), seed);
    Member created = new Member();
    created.setEmail((String) result.get("email"));
    created.setName((String) result.get("name"));
    return new MemberCreation(created, JsonUtils.map(result.get("metrics")));
  }

  // 테스트 코드: 인물 설정과 초기 프로필을 생성하며 일반 회원가입에서는 호출하지 않는다.
  public Map<String, Object> createMember(String email, String name, String seed) {
    if (email == null || email.length() > 254
        || !email.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+")) {
      throw ApiException.invalid("올바른 회원 이메일을 입력해 주세요.");
    }
    Validation.text(name, 80, "이름");
    Validation.text(seed, 3000, "인물 설명");
    if (memberDao.selectMember(email) != null) {
      throw ApiException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("seed", seed);
    input.put("catalog", catalog.analysisDocument());
    Result result = ai.structured("generation", Prompts.PERSONA, input, schemas.persona(catalog));
    Map<String, Object> persona = result.data();
    Map<String, Object> scores = JsonUtils.map(persona.get("scores"));
    if (scores.size() != 140 || JsonUtils.text(persona.get("biography")).isBlank()) {
      throw ApiException.invalid("가상 인물 설정 오류입니다.");
    }
    for (String code : catalog.codes()) {
      Validation.score(scores.get(code));
    }
    try {
      tx.executeWithoutResult(
        s -> {
          memberDao.insertLabMember(email, name, JsonUtils.write(json, persona));
          for (String domain : catalog.domains().keySet()) {
            profiles.initialize(domain, email);
          }
        });
    } catch (DuplicateKeyException duplicate) {
      throw ApiException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("email", email);
    r.put("name", name);
    r.put("metrics", AiUsage.metrics(result));
    return r;
  }
}
