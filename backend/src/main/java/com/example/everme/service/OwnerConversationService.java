package com.example.everme.service;

import com.example.everme.support.MessageWriter;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.Timing;
import com.example.everme.common.AiUsage;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 사용자 대화 생성·입력·원문 저장·주제와 이력을 관리한다.
@Service
public class OwnerConversationService {
  private static final Logger log = LoggerFactory.getLogger(OwnerConversationService.class);
  private final AnalysisService analysis;
  private final DashboardAssessmentService assessments;
  private final MemoryService memory;
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final MessageWriter messages;
  private final ContextService contexts;

  public OwnerConversationService(SessionDao sessionDao, MessageDao messageDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, MessageWriter messages, ContextService contexts, MemoryService memory, AnalysisService analysis, DashboardAssessmentService assessments) {
    this.analysis = analysis;
    this.assessments = assessments;
    this.memory = memory;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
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

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(String ownerEmail, Sessions session, SessionMessages message) {
    return message(ownerEmail, session.getSessionId(), session.getTopic(), message.getUserText());
  }

  // 직접 입력한 사용자 발언의 AI 응답을 생성하고 원문을 저장한다.
  public Map<String, Object> message(
      String user, Long existing, String requestedTopic, String content) {
    try (Timing timing = new Timing("dialogue.message")) {
      Instant receivedAt = Instant.now();
      Validation.text(content, 8000, "메시지");
      records.requireMember(user);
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
      try {
        analysis.analyzeCompletedContexts(user, batch);
        assessments.assessIfChanged(user);
      } catch (RuntimeException failure) {
        log.error("owner_analysis_deferred ownerEmail={} sessionId={}", user, batch, failure);
      }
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
            int n = 0;
            if (existing == null) {
              sessionDao.insertOwnerSession(batch, user, storedTopic);
            } else {
              Map<String, Object> now = records.requireBatch(user, batch);
              List<Map<String, Object>> existingTurns = messageDao.selectAllSessionMessages(batch);
              if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                  || ((!Objects.equals(now.get("status"), target.get("status"))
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
              {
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


  // 본인 미분석 세션을 차례로 반영한 뒤 누적 프로필을 한 번 평가한다.
  public Map<String, Object> refreshPending(String email) {
    int analyzedSessions = 0;
    int failedSessions = 0;
    for (QueryResponse.Session session : batches(email)) {
      if (session.getTurnCount() == null || session.getTurnCount() == 0
          || "saved".equals(session.getStatus())) continue;
      try {
        if (analysis.analyzePendingContexts(email, session.getId()) > 0) analyzedSessions++;
      } catch (RuntimeException failure) {
        failedSessions++;
        log.error("owner_manual_analysis_failed ownerEmail={} sessionId={}", email, session.getId(), failure);
      }
    }
    boolean assessmentFailed = false;
    try {
      assessments.assessIfChanged(email);
    } catch (RuntimeException failure) {
      assessmentFailed = true;
      log.error("owner_manual_assessment_failed ownerEmail={}", email, failure);
    }
    return Map.of("analyzedSessions", analyzedSessions, "failedSessions", failedSessions,
        "assessmentFailed", assessmentFailed);
  }


}
