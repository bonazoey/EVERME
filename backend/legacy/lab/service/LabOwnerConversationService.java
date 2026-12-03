package com.example.everme.lab.service;

import com.example.everme.lab.support.LabMessageWriter;
import com.example.everme.lab.support.LabCatalog;
import com.example.everme.lab.support.LabValidation;

import com.example.everme.lab.ai.LabAi;
import com.example.everme.lab.ai.LabAi.Result;
import com.example.everme.lab.ai.LabSchemas;
import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.common.LabRunPolicy;
import com.example.everme.lab.common.LabTiming;
import com.example.everme.lab.common.LabUsage;
import com.example.everme.lab.dao.LabSessionDao;
import com.example.everme.lab.dao.LabMessageDao;
import com.example.everme.lab.dao.LabRunDao;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.prompt.LabPrompts;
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
@Profile("clone-lab")
public class LabOwnerConversationService {
  private final LabMemoryService memory;
  private final LabSessionDao labSessionDao;
  private final LabMessageDao labMessageDao;
  private final LabRunDao labRunDao;
  private final LabMemberService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final LabCatalog catalog;
  private final LabSchemas schemas;
  private final LabAi ai;
  private final LabMessageWriter messages;
  private final LabContextService contexts;

  public LabOwnerConversationService(LabSessionDao labSessionDao, LabMessageDao labMessageDao, LabRunDao labRunDao, LabMemberService records, ObjectMapper json, TransactionTemplate tx, LabCatalog catalog, LabSchemas schemas, LabAi ai, LabMessageWriter messages, LabContextService contexts, LabMemoryService memory) {
    this.memory = memory;
    this.labSessionDao = labSessionDao;
    this.labMessageDao = labMessageDao;
    this.labRunDao = labRunDao;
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
    Map<String, Object> turn = LabJson.object();
    turn.put("user", user);
    turn.put("assistant", assistant);
    return turn;
  }

  // 가상 인물에 맞는 대화 10쌍을 생성하고 같은 세션에 저장한다.
  public Map<String, Object> generate(String ownerEmail, Sessions session) {
    return generate(ownerEmail, session.getTopic(), false);
  }

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(String ownerEmail, Sessions session, SessionMessages message) {
    return message(ownerEmail, session.getSessionId(), session.getTopic(), message.getUserText());
  }

  // 가상 인물에 맞는 대화 10쌍을 생성하고 같은 세션에 저장한다.
  public Map<String, Object> generate(String user, String topic, boolean automatic) {
    return generate(user, topic, automatic, null);
  }

  // 선택한 세션의 주제로 대화 10쌍을 이어 생성한다.
  public Map<String, Object> append(String user, Long batch) {
    return generate(user, records.requireBatch(user, batch).get("topic").toString(), false, batch);
  }

  // 자동 실행에서 예약한 세션에 다음 대화 구간을 추가한다.
  public Map<String, Object> appendAutomatic(String user, Long batch) {
    return generate(user, records.requireBatch(user, batch).get("topic").toString(), true, batch);
  }

  // 가상 인물에 맞는 대화 10쌍을 생성하고 같은 세션에 저장한다.
  private Map<String, Object> generate(String user, String topic, boolean automatic, Long existing) {
    try (LabTiming timing = new LabTiming("dialogue.generate")) {
      Instant receivedAt = Instant.now();
      topic = topic == null ? "" : topic.strip();
      if (topic.length() > 1000) {
        throw LabException.bad("주제를 확인해 주세요.");
      }
      Map<String, Object> row = records.requireMember(user);
      manualAllowed(row, automatic);
      Map<String, Object> target = existing == null ? null : records.requireBatch(user, existing);
      List<Map<String, Object>> original = existing == null ? List.<Map<String, Object>>of()
          : labMessageDao.selectAllSessionMessages(existing);
      // 인물 설정은 합성 대화 생성에만 전달하며 분석·대변인 답변에는 전달하지 않는다.
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("topic", topic);
      input.put("persona", LabJson.parse(json, row.get("persona")));
      input.put("continuation", existing != null);
      if (existing != null)
        input.putAll(contexts.prepare(existing));
      timing.mark("load_db_and_prepare_input");
      Result result = ai.structured("generation", LabPrompts.GENERATION, input, schemas.turns());
      timing.mark("generate_llm");
      Object turnsValue = result.data().get("turns");
      List<Object> turns = LabJson.list(turnsValue);
      if (!LabJson.isList(turnsValue) || turns.size() != 10) {
        throw LabException.invalid("정확히 10쌍의 대화가 필요합니다.");
      }
      for (Object t : turns) {
        LabValidation.text(LabJson.text(LabJson.path(t, "user")), 8000, "사용자 발언");
        LabValidation.text(LabJson.text(LabJson.path(t, "assistant")), 8000, "AI 응답");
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
      r.put("metrics", LabUsage.metrics(result));
      timing.mark("read_response_from_db");
      timing.success();
      return r;
    }
  }

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(
      String user, Long existing, String requestedTopic, String content) {
    try (LabTiming timing = new LabTiming("dialogue.message")) {
      Instant receivedAt = Instant.now();
      LabValidation.text(content, 8000, "메시지");
      manualAllowed(records.requireMember(user), false);
      Map<String, Object> target = existing == null ? null : records.requireBatch(user, existing);
      String topic = target != null
          ? target.get("topic").toString()
          : requestedTopic == null ? "" : requestedTopic.strip();
      if (topic.length() > 1000) {
        throw LabException.bad("주제를 확인해 주세요.");
      }
      List<Map<String, Object>> original = existing == null ? List.<Map<String, Object>>of()
          : labMessageDao.selectAllSessionMessages(existing);
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("topic", topic);
      input.put("content", content);
      if (existing != null)
        input.putAll(contexts.prepare(existing));
      timing.mark("load_db_and_prepare_input");
      Result result = ai.structured(
          "answer",
          LabPrompts.OWNER_REPLY,
          input,
          schemas.object(Map.of("assistant", schemas.string())));
      timing.mark("answer_llm");
      String reply = LabJson.text(result.data().get("assistant"));
      LabValidation.text(reply, 8000, "AI 응답");
      List<Object> turns = LabJson.array();
      turns.add(pair(content, reply));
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
      response.put("metrics", LabUsage.metrics(result));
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
      LabAi.Result result,
      Instant receivedAt,
      Instant answeredAt,
      boolean synthetic) {
    try (LabTiming timing = new LabTiming("dialogue.store")) {
      String resolvedTopic = topic;
      if (topic.isBlank() && original.size() + turns.size() >= 10) {
        Map<String, Object> input = new LinkedHashMap<>();
        List<Object> first = LabJson.childList(input, "turns");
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
            LabPrompts.TOPIC,
            input,
            schemas.object(Map.of("topic", schemas.string())));
        resolvedTopic = LabJson.text(inferred.data().get("topic")).strip();
        LabValidation.text(resolvedTopic, 80, "자동 확정 주제");
      }
      timing.mark("infer_topic_if_required");
      List<float[]> preparedVectors;
      try {
        preparedVectors = ai.embed(turns.stream().map(t -> LabJson.text(LabJson.path(t, "user"))).toList());
      } catch (LabException failure) {
        LoggerFactory.getLogger(LabOwnerConversationService.class)
            .warn(
                "lab_embedding_deferred ownerEmail={} pairCount={} reason={}",
                user,
                turns.size(),
                failure.getMessage());
        preparedVectors = new ArrayList<>(Collections.nCopies(turns.size(), null));
      }
      final List<float[]> turnVectors = preparedVectors;
      if (turnVectors.size() != turns.size())
        throw LabException.invalid("대화 임베딩 개수가 다릅니다.");
      final String storedTopic = resolvedTopic;
      Long batch = existing == null ? records.nextId("sessions", "session_id") : existing;
      tx.executeWithoutResult(
          s -> {
            Map<String, Object> current = records.lockMember(user);
            manualAllowed(current, automatic);
            int n = 0;
            Map<String, Object> run = LabJson.parseMap(json, labRunDao.selectLatestRun((String) current.get("email")));
            boolean pipeline = automatic && LabRunPolicy.PIPELINE_MODE.equals(LabJson.text(run.get("mode")));
            if (existing == null) {
              labSessionDao.insertOwnerSession(batch, user, storedTopic);
            } else {
              Map<String, Object> now = records.requireBatch(user, batch);
              List<Map<String, Object>> existingTurns = labMessageDao.selectAllSessionMessages(batch);
              if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                  || (!pipeline
                      && (!Objects.equals(now.get("status"), target.get("status"))
                          || !Objects.equals(now.get("analysis"), target.get("analysis"))))) {
                throw LabException.conflict("대화 또는 분석이 변경되었습니다. 다시 추가해 주세요.");
              }
              Map<String, Object> checkpoint = new LinkedHashMap<>();
              Map<String, Object> previousDetails = LabJson.parseMap(json, now.get("analysis"));
              for (String field : List.of("processedEvidence", "turnCount"))
                if (previousDetails.containsKey(field))
                  checkpoint.put(field, previousDetails.get(field));
              List<Object> processed = LabJson.childList(checkpoint, "processedSourceIds");
              if ("saved".equals(now.get("status"))) {
                for (Map<String, Object> t : existingTurns) {
                  processed.add(t.get("id").toString());
                }
              } else {
                Object ids = previousDetails.get("processedSourceIds");
                if (LabJson.isList(ids)) {
                  checkpoint.put("processedSourceIds", ids);
                }
              }
              Object cachedSummaries = previousDetails.get("summaryCache");
              if (LabJson.isMap(cachedSummaries)) {
                checkpoint.put("summaryCache", cachedSummaries);
              }
              if (!pipeline) {
                labSessionDao.updateSessionAnalysis(batch, LabJson.write(json, checkpoint));
                labMessageDao.updateMessagesPending(batch);
              }
              n = ((Number) now.get("turn_count")).intValue();
              if (!storedTopic.equals(topic)) {
                labSessionDao.updateSessionTopic(batch, storedTopic);
              }
            }
            List<Object> createdIds = LabJson.array();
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
                  LabJson.text(LabJson.path(turn, "user")),
                  LabJson.text(LabJson.path(turn, "assistant")),
                  turnVectors.get(vectorIndex++),
                  receivedAt,
                  answeredAt,
                  synthetic,
                  null);
              createdIds.add(id.toString());
            }
            Map<String, Object> counted = LabJson.parseMap(json, records.requireBatch(user, batch).get("analysis"));
            counted.put("turnCount", n);
            labSessionDao.updateSessionAnalysis(batch, LabJson.write(json, counted));
            memory.retain(user, user, "owner");
            if (pipeline) {
              if (LabJson.integer(LabJson.path(run, "generationReservation", "from")) != from
                  || !batch.toString().equals(LabJson.text(run.get("batchId")))) {
                throw LabException.conflict("Generation reservation changed");
              }
              Map<String, Object> details = LabJson.parseMap(json, records.requireBatch(user, batch).get("analysis"));
              Map<String, Object> segment = LabJson.object();
              LabJson.childList(details, "segments").add(segment);
              segment.put("number", from / 10 + 1);
              segment.put("from", from);
              segment.put("to", n);
              segment.put("sourceIds", createdIds);
              segment.put("status", "generated");
              segment.put("generationMetrics", LabUsage.metrics(result));
              labSessionDao.updateSessionAnalysis(batch, LabJson.write(json, details));
              run.put("generatedPairs", n);
              run.put("generationPhase", n >= 1000 ? "completed" : "waiting");
              run.remove("generationReservation");
              LabUsage.accumulate(run, LabUsage.metrics(result));
              labRunDao.insertRunState(user, LabJson.write(json, run));
            }
            if (automatic && !pipeline) {
              Map<String, Object> state = LabJson.parseMap(json, labRunDao.selectLatestRun((String) current.get("email")));
              state.put("batchId", batch.toString());
              if ("single-session-v1".equals(LabJson.text(state.get("mode")))) {
                state.put("generatedPairs", n);
                state.put("completedPairs", n);
                state.put("completedBatches", n / 10);
                Map<String, Object> used = LabUsage.metrics(result);
                for (String metric : List.of("inputTokens", "outputTokens", "elapsedMs")) {
                  state.put(
                      metric,
                      LabJson.longValue(state.get(metric)) + LabJson.longValue(used.get(metric)));
                }
              } else {
                state.put("generationMetrics", LabUsage.metrics(result));
              }
              labRunDao.insertRunState(user, LabJson.write(json, state));
            }
          });
      timing.mark("db_transaction");
      contexts.recorded(batch);
      timing.success();
      return batch;
    }
  }

  // 소유자의 대화 세션 목록을 조회한다.
  public List<LabQueryResponse.Session> batches(String user) {
    records.requireMember(user);
    return labSessionDao.selectAllOwnerSessions(user).stream().map(LabQueryResponse.Session::from).toList();
  }

  // 세션의 원문과 분석 초안을 조회한다.
  public Map<String, Object> batch(String user, Long batch) {
    Map<String, Object> row = records.requireBatch(user, batch);
    Map<String, Object> r = new LinkedHashMap<>(row);
    r.put("analysis", LabJson.parse(json, row.get("analysis")));
    r.put("turns", labMessageDao.selectAllSessionMessages(batch));
    return r;
  }

  private void manualAllowed(Map<String, Object> row, boolean automatic) {
    LabRunPolicy.checkManual(LabJson.parseMap(json, labRunDao.selectLatestRun((String) row.get("email"))), automatic);
  }
}
