package com.example.everme.service;

import com.example.everme.support.MessageWriter;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.RunPolicy;
import com.example.everme.common.Timing;
import com.example.everme.common.AiUsage;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 사용자 대화 생성·입력·원문 저장·주제와 이력을 관리한다.
@Service
@Profile("!clone-lab")
public class OwnerConversationService {
  private final MemoryService memory;
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final RunDao runDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final MessageWriter messages;
  private final ContextService contexts;

  public OwnerConversationService(SessionDao sessionDao, MessageDao messageDao, RunDao runDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, MessageWriter messages, ContextService contexts, MemoryService memory) {
    this.memory = memory;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.runDao = runDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.catalog = catalog;
    this.schemas = schemas;
    this.ai = ai;
    this.messages = messages;
    this.contexts = contexts;
  }

  private static Map<String, Object> pair(Object user, Object assistant) {
    Map<String, Object> turn = JsonUtils.object();
    turn.put("user", user);
    turn.put("assistant", assistant);
    return turn;
  }

  // 테스트 코드: 가상 인물에 맞는 대화 10쌍을 생성한다. 일반 메시지 전송에서는 사용하지 않는다.
  public Map<String, Object> generate(String ownerEmail, Sessions session) {
    return generate(ownerEmail, session.getTopic(), false);
  }

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(String ownerEmail, Sessions session, SessionMessages message) {
    return message(ownerEmail, session.getSessionId(), session.getTopic(), message.getUserText());
  }

  // 테스트 코드: 가상 인물 대화 생성을 수동 또는 자동 실행에서 호출한다.
  public Map<String, Object> generate(String user, String topic, boolean automatic) {
    return generate(user, topic, automatic, null);
  }

  // 테스트 코드: 선택한 세션의 주제로 합성 대화 10쌍을 이어 생성한다.
  public Map<String, Object> append(String user, Long batch) {
    return generate(user, records.requireBatch(user, batch).get("topic").toString(), false, batch);
  }

  // 테스트 코드: 자동 실행에서 예약한 세션에 다음 합성 대화 구간을 추가한다.
  public Map<String, Object> appendAutomatic(String user, Long batch) {
    return generate(user, records.requireBatch(user, batch).get("topic").toString(), true, batch);
  }

  // 테스트 코드: 합성 대화를 생성하고 원문·구간 상태를 같은 트랜잭션에서 저장한다.
  private Map<String, Object> generate(String user, String topic, boolean automatic, Long existing) {
    try (Timing timing = new Timing("dialogue.generate")) {
      Instant receivedAt = Instant.now();
      topic = topic == null ? "" : topic.strip();
      if (topic.length() > 1000) {
        throw ApiException.bad("주제를 확인해 주세요.");
      }
      Map<String, Object> row = records.requireMember(user);
      manualAllowed(row, automatic);
      Map<String, Object> target = existing == null ? null : records.requireBatch(user, existing);
      List<Map<String, Object>> original = existing == null ? List.<Map<String, Object>>of()
          : messageDao.selectAllSessionMessages(existing);
      // 인물 설정은 합성 대화 생성에만 전달하며 분석·대변인 답변에는 전달하지 않는다.
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("topic", topic);
      input.put("persona", JsonUtils.parse(json, row.get("persona")));
      input.put("continuation", existing != null);
      if (existing != null)
        input.putAll(contexts.prepare(existing));
      timing.mark("load_db_and_prepare_input");
      Result result = ai.structured("generation", Prompts.GENERATION, input, schemas.turns());
      timing.mark("generate_llm");
      Object turnsValue = result.data().get("turns");
      List<Object> turns = JsonUtils.list(turnsValue);
      if (!JsonUtils.isList(turnsValue) || turns.size() != 10) {
        throw ApiException.invalid("정확히 10쌍의 대화가 필요합니다.");
      }
      for (Object t : turns) {
        Validation.text(JsonUtils.text(JsonUtils.path(t, "user")), 8000, "사용자 발언");
        Validation.text(JsonUtils.text(JsonUtils.path(t, "assistant")), 8000, "AI 응답");
      }
      timing.mark("validate_turns");
      Long batch = storeTurns(
          user,
          topic,
          automatic,
          existing,
          target,
          original,
          turns,
          result,
          receivedAt,
          Instant.now(),
          true);
      timing.mark("store_turns_including_topic");
      Map<String, Object> r = batch(user, batch);
      r.put("metrics", AiUsage.metrics(result));
      timing.mark("read_response_from_db");
      timing.success();
      return r;
    }
  }

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(
      String user, Long existing, String requestedTopic, String content) {
    try (Timing timing = new Timing("dialogue.message")) {
      Instant receivedAt = Instant.now();
      Validation.text(content, 8000, "메시지");
      manualAllowed(records.requireMember(user), false);
      Map<String, Object> target = existing == null ? null : records.requireBatch(user, existing);
      String topic = target != null
          ? target.get("topic").toString()
          : requestedTopic == null ? "" : requestedTopic.strip();
      if (topic.length() > 1000) {
        throw ApiException.bad("주제를 확인해 주세요.");
      }
      List<Map<String, Object>> original = existing == null ? List.<Map<String, Object>>of()
          : messageDao.selectAllSessionMessages(existing);
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("topic", topic);
      input.put("content", content);
      if (existing != null)
        input.putAll(contexts.prepare(existing));
      timing.mark("load_db_and_prepare_input");
      Result result = ai.structured(
          "answer",
          Prompts.OWNER_REPLY_WITH_CLASSIFICATION,
          input,
          schemas.ownerReplyWithClassification());
      timing.mark("answer_llm");
      String reply = JsonUtils.text(result.data().get("assistant"));
      Validation.text(reply, 8000, "AI 응답");
      List<Object> turns = JsonUtils.array();
      Map<String, Object> turn = pair(content, reply);
      Map<String, Object> classification = JsonUtils.map(result.data().get("userMessageClassification"));
      String level = JsonUtils.text(classification.get("level"));
      if (!List.of("L1", "L2", "L3", "L4").contains(level)) {
        throw ApiException.invalid("사용자 메시지의 공개 등급 판정이 올바르지 않습니다.");
      }
      String reason = JsonUtils.text(classification.get("reason"));
      Validation.text(reason, 1000, "공개 등급 판정 이유");
      turn.put("classification", Map.of("level", level, "reason", reason,
          "policyVersion", Prompts.MESSAGE_CLASSIFICATION_POLICY_VERSION, "source", "model"));
      turns.add(turn);
      timing.mark("validate_turns");
      Long batch = storeTurns(
          user,
          topic,
          false,
          existing,
          target,
          original,
          turns,
          result,
          receivedAt,
          Instant.now(),
          false);
      timing.mark("store_turns_including_topic");
      Map<String, Object> response = batch(user, batch);
      response.put("metrics", AiUsage.metrics(result));
      timing.mark("read_response_from_db");
      timing.success();
      return response;
    }
  }

  // 주제를 확정하고 원문과 자동 실행 체크포인트를 함께 저장한다.
  private Long storeTurns(
      String user,
      String topic,
      boolean automatic,
      Long existing,
      Map<String, Object> target,
      List<Map<String, Object>> original,
      List<Object> turns,
      Ai.Result result,
      Instant receivedAt,
      Instant answeredAt,
      boolean synthetic) {
    try (Timing timing = new Timing("dialogue.store")) {
      String resolvedTopic = topic;
      if (topic.isBlank() && original.size() + turns.size() >= 10) {
        Map<String, Object> input = new LinkedHashMap<>();
        List<Object> first = JsonUtils.childList(input, "turns");
        for (Map<String, Object> turn : original) {
          if (first.size() == 10) {
            break;
          }
          first.add(pair(turn.get("user_text"), turn.get("assistant_text")));
        }
        for (Object turn : turns) {
          if (first.size() == 10) {
            break;
          }
          first.add(turn);
        }
        Result inferred = ai.structured(
            "summary",
            Prompts.TOPIC,
            input,
            schemas.object(Map.of("topic", schemas.string())));
        resolvedTopic = JsonUtils.text(inferred.data().get("topic")).strip();
        Validation.text(resolvedTopic, 80, "자동 확정 주제");
      }
      timing.mark("infer_topic_if_required");
      List<float[]> preparedVectors;
      try {
        preparedVectors = ai.embed(turns.stream().map(t -> JsonUtils.text(JsonUtils.path(t, "user"))).toList());
      } catch (ApiException failure) {
        LoggerFactory.getLogger(OwnerConversationService.class)
            .warn(
                "lab_embedding_deferred ownerEmail={} pairCount={} reason={}",
                user,
                turns.size(),
                failure.getMessage());
        preparedVectors = new ArrayList<>(Collections.nCopies(turns.size(), null));
      }
      final List<float[]> turnVectors = preparedVectors;
      if (turnVectors.size() != turns.size())
        throw ApiException.invalid("대화 임베딩 개수가 다릅니다.");
      final String storedTopic = resolvedTopic;
      Long batch = existing == null ? records.nextId("sessions", "session_id") : existing;
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> current = records.lockMember(user);
            manualAllowed(current, automatic);
            int n = 0;
            Map<String, Object> run = JsonUtils.parseMap(json, runDao.selectLatestRun((String) current.get("email")));
            boolean pipeline = automatic && RunPolicy.PIPELINE_MODE.equals(JsonUtils.text(run.get("mode")));
            if (existing == null) {
              sessionDao.insertOwnerSession(batch, user, storedTopic);
            } else {
              Map<String, Object> now = records.requireBatch(user, batch);
              List<Map<String, Object>> existingTurns = messageDao.selectAllSessionMessages(batch);
              if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                  || (!pipeline
                      && (!Objects.equals(now.get("status"), target.get("status"))
                          || !Objects.equals(now.get("analysis"), target.get("analysis"))))) {
                throw ApiException.conflict("대화 또는 분석이 변경되었습니다. 다시 추가해 주세요.");
              }
              Map<String, Object> checkpoint = new LinkedHashMap<>();
              Map<String, Object> previousDetails = JsonUtils.parseMap(json, now.get("analysis"));
              for (String field : List.of("processedEvidence", "turnCount", "ownerAnalyzedThrough"))
                if (previousDetails.containsKey(field))
                  checkpoint.put(field, previousDetails.get(field));
              List<Object> processed = JsonUtils.childList(checkpoint, "processedSourceIds");
              if ("saved".equals(now.get("status"))) {
                for (Map<String, Object> t : existingTurns) {
                  processed.add(t.get("id").toString());
                }
              } else {
                Object ids = previousDetails.get("processedSourceIds");
                if (JsonUtils.isList(ids)) {
                  checkpoint.put("processedSourceIds", ids);
                }
              }
              Object cachedSummaries = previousDetails.get("summaryCache");
              if (JsonUtils.isMap(cachedSummaries)) {
                checkpoint.put("summaryCache", cachedSummaries);
              }
              if (!pipeline) {
                sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, checkpoint));
                messageDao.updateMessagesPending(batch);
              }
              n = ((Number) now.get("turn_count")).intValue();
              if (!storedTopic.equals(topic)) {
                sessionDao.updateSessionTopic(batch, storedTopic);
              }
            }
            List<Object> createdIds = JsonUtils.array();
            int from = n + 1;
            int vectorIndex = 0;
            for (Object turn : turns) {
              Long id = records.nextId("session_messages", "id");
              messages.turn(
                  id,
                  user,
                  user,
                  batch,
                  "owner",
                  ++n,
                  JsonUtils.text(JsonUtils.path(turn, "user")),
                  JsonUtils.text(JsonUtils.path(turn, "assistant")),
                  turnVectors.get(vectorIndex++),
                  receivedAt,
                  answeredAt,
                  synthetic,
                  null,
                  JsonUtils.map(JsonUtils.path(turn, "classification")));
              createdIds.add(id.toString());
            }
            Map<String, Object> counted = JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
            counted.put("turnCount", n);
            sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, counted));
            memory.retain(user, user, "owner");
            if (pipeline) {
              if (JsonUtils.integer(JsonUtils.path(run, "generationReservation", "from")) != from
                  || !batch.toString().equals(JsonUtils.text(run.get("batchId")))) {
                throw ApiException.conflict("Generation reservation changed");
              }
              Map<String, Object> details = JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
              Map<String, Object> segment = JsonUtils.object();
              JsonUtils.childList(details, "segments").add(segment);
              segment.put("number", from / 10 + 1);
              segment.put("from", from);
              segment.put("to", n);
              segment.put("sourceIds", createdIds);
              segment.put("status", "generated");
              segment.put("generationMetrics", AiUsage.metrics(result));
              sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, details));
              run.put("generatedPairs", n);
              run.put("generationPhase", n >= 1000 ? "completed" : "waiting");
              run.remove("generationReservation");
              AiUsage.accumulate(run, AiUsage.metrics(result));
              runDao.insertRunState(user, JsonUtils.write(json, run));
            }
            if (automatic && !pipeline) {
              Map<String, Object> state = JsonUtils.parseMap(json, runDao.selectLatestRun((String) current.get("email")));
              state.put("batchId", batch.toString());
              if ("single-session-v1".equals(JsonUtils.text(state.get("mode")))) {
                state.put("generatedPairs", n);
                state.put("completedPairs", n);
                state.put("completedBatches", n / 10);
                Map<String, Object> used = AiUsage.metrics(result);
                for (String metric : List.of("inputTokens", "outputTokens", "elapsedMs")) {
                  state.put(
                      metric,
                      JsonUtils.longValue(state.get(metric)) + JsonUtils.longValue(used.get(metric)));
                }
              } else {
                state.put("generationMetrics", AiUsage.metrics(result));
              }
              runDao.insertRunState(user, JsonUtils.write(json, state));
            }
          });
      timing.mark("db_transaction");
      contexts.recorded(batch);
      timing.success();
      return batch;
    }
  }

  // 소유자의 대화 세션 목록을 조회한다.
  public List<QueryResponse.Session> batches(String user) {
    records.requireMember(user);
    return sessionDao.selectAllOwnerSessions(user).stream().map(QueryResponse.Session::from).toList();
  }

  // 세션의 원문과 분석 초안을 조회한다.
  public Map<String, Object> batch(String user, Long batch) {
    Map<String, Object> row = records.requireBatch(user, batch);
    Map<String, Object> r = new LinkedHashMap<>(row);
    r.put("analysis", JsonUtils.parse(json, row.get("analysis")));
    r.put("turns", messageDao.selectAllSessionMessages(batch));
    return r;
  }

  private void manualAllowed(Map<String, Object> row, boolean automatic) {
    RunPolicy.checkManual(JsonUtils.parseMap(json, runDao.selectLatestRun((String) row.get("email"))), automatic);
  }
}
