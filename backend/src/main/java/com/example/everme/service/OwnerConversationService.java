package com.example.everme.service;

import java.util.concurrent.CancellationException;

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
import com.example.everme.common.Vectors;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.CloneAssessmentDomains;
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
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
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
  private final ProfileDao profileDao;

  public OwnerConversationService(SessionDao sessionDao, MessageDao messageDao, RunDao runDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, MessageWriter messages, ContextService contexts, MemoryService memory, ProfileDao profileDao) {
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
    this.profileDao = profileDao;
  }

  // 분석의 부족한 정보와 최근 발언을 참고해 대화 시작 질문을 매번 새로 만든다.
  public List<String> conversationStarters(String email) {
    List<String> gaps = new ArrayList<>();
    CloneAssessments assessment = profileDao.selectLatestCloneAssessment(email);
    if (assessment != null) {
      for (CloneAssessmentDomains domain : profileDao.selectAllCloneAssessmentDomains(assessment.getId())) {
        if (domain.getMissingInformation() == null) continue;
        int fromDomain = 0;
        for (Object item : domain.getMissingInformation()) {
          if (!(item instanceof Map<?, ?> entry) || !(entry.get("text") instanceof String value)) continue;
          String text = value.strip();
          if (!text.isEmpty() && !gaps.contains(text)) {
            gaps.add(text);
            fromDomain++;
          }
          if (fromDomain == 3 || gaps.size() == 20) break;
        }
        if (gaps.size() == 20) break;
      }
    }
    List<String> recent = new ArrayList<>();
    List<Map<String, Object>> messages = messageDao.selectAllRecentOwnerMessages(email);
    if (messages != null) {
      for (int i = Math.max(0, messages.size() - 10); i < messages.size(); i++) {
        String value = JsonUtils.text(messages.get(i).get("user_text"));
        if (!value.isBlank()) recent.add(value.length() > 500 ? value.substring(0, 500) : value);
      }
    }
    try {
      String instructions = Prompts.OWNER_CONVERSATION_STARTERS;
      Ai.Result result = ai.structured("generation", instructions,
          Map.of("analysisGaps", gaps, "recentUserMessages", recent),
          schemas.object(Map.of("questions", schemas.array(schemas.string(), 3, 3))));
      List<String> questions = new ArrayList<>();
      for (Object item : JsonUtils.list(result.data().get("questions"))) {
        if (!(item instanceof String value)) continue;
        String question = value.strip();
        if (!question.isEmpty() && question.length() <= 200 && !questions.contains(question)) questions.add(question);
      }
      return questions;
    } catch (RuntimeException failure) {
      LoggerFactory.getLogger(OwnerConversationService.class).warn("owner_conversation_starters_failed reason={}", failure.getMessage());
      return List.of();
    }
  }

  // 본인 대화방 제목을 변경한다.
  public void rename(String email, Long sessionId, String title) {
    String trimmed = title == null ? "" : title.trim();
    if (trimmed.isEmpty() || trimmed.length() > 1000) throw ApiException.bad("대화 제목을 확인해 주세요.");
    if (sessionDao.updateOwnerSessionTopic(email, sessionId, trimmed) == 0) {
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    }
  }

  public void deactivate(String email, Long sessionId) {
    tx.executeWithoutResult(status -> {
      if (sessionDao.deactivateOwnerSession(email, sessionId) == 0)
        throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      contexts.deactivateSession(sessionId);
    });
  }

  public Map<String, Object> correctMessage(String email, Long sessionId, Long messageId, String content) {
    Validation.text(content, 8000, "메시지");
    return rewriteMessage(email, sessionId, messageId, content, false);
  }

  public Map<String, Object> regenerateMessage(String email, Long sessionId, Long messageId) {
    return rewriteMessage(email, sessionId, messageId, null, true);
  }

  private Map<String, Object> rewriteMessage(String email, Long sessionId, Long messageId,
      String requestedContent, boolean regenerate) {
    manualAllowed(records.requireMember(email), false);
    Map<String, Object> session = records.requireBatch(email, sessionId);
    Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null) throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    if (!mutableMessage(session, message))
      throw ApiException.conflict("이미 분석된 발언은 수정하거나 답변을 재생성할 수 없습니다.");
    String content = regenerate ? JsonUtils.text(message.get("user_text")) : requestedContent;
    Validation.text(content, 8000, "메시지");
    Map<String, Object> input = new LinkedHashMap<>(contexts.prepareBefore(sessionId, messageId));
    input.put("content", content);
    input.put("topic", JsonUtils.text(session.get("topic")));
    input.put("suggestedQuestions", List.of());
    input.put("selectedQuestion", "");
    try {
      input.put("pastUserStatements", memory.ownerRelated(email, sessionId, content));
    } catch (RuntimeException failure) {
      LoggerFactory.getLogger(OwnerConversationService.class).warn("owner_memory_search_failed", failure);
    }
    String instructions = Prompts.OWNER_REPLY_WITH_CLASSIFICATION;
    if (regenerate) {
      input.put("previousAnswer", JsonUtils.text(message.get("assistant_text")));
      instructions += "\n" + Prompts.OWNER_REGENERATE;
    }
    Result result = ai.structured("answer", instructions, input, schemas.ownerReplyWithClassification());
    String reply = JsonUtils.text(result.data().get("assistant"));
    Validation.text(reply, 20000, "AI 응답");
    Map<String, Object> classification = replyClassification(result);
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("user_text", content);
    metadata.put("assistant_text", reply);
    metadata.put("classification", classification);
    metadata.put("access_level", Integer.parseInt(JsonUtils.text(classification.get("level")).substring(1)));
    metadata.put("response", result.data());
    metadata.put("edited_at", Instant.now().toString());
    metadata.put("assistant_received_at", Instant.now().toString());
    String vector = null;
    try {
      vector = Vectors.format(ai.embed(List.of(content)).getFirst());
    } catch (RuntimeException failure) {
      LoggerFactory.getLogger(OwnerConversationService.class).warn("owner_correction_embedding_deferred", failure);
    }
    String embedding = vector;
    tx.executeWithoutResult(status -> {
      manualAllowed(records.lockMember(email), false);
      sessionDao.selectSessionForUpdate(sessionId);
      if (messageDao.updateOwnerMessageReply(email, sessionId, messageId, content, reply,
          JsonUtils.text(message.get("user_text")), JsonUtils.text(message.get("assistant_text")),
          JsonUtils.write(json, metadata), embedding) != 1)
        throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
      contexts.correctMessage(messageId, content, reply);
      records.updateRequestedMemory(email, messageId, requestedMemory(result), JsonUtils.text(classification.get("level")));
    });
    return batch(email, sessionId);
  }

  private String requestedMemory(Result result) {
    String value = JsonUtils.text(result.data().get("requestedMemory")).strip();
    if (value.length() > 8000) throw ApiException.invalid("기억할 내용이 너무 깁니다.");
    return value;
  }

  private Map<String, Object> replyClassification(Result result) {
    Map<String, Object> classification = JsonUtils.map(result.data().get("userMessageClassification"));
    String level = JsonUtils.text(classification.get("level"));
    if (!List.of("L1", "L2", "L3", "L4").contains(level))
      throw ApiException.invalid("사용자 메시지의 공개 등급 판정이 올바르지 않습니다.");
    String reason = JsonUtils.text(classification.get("reason"));
    Validation.text(reason, 1000, "공개 등급 판정 이유");
    return Map.of("level", level, "reason", reason,
        "policyVersion", Prompts.MESSAGE_CLASSIFICATION_POLICY_VERSION, "source", "model");
  }

  public boolean deactivateMessage(String email, Long sessionId, Long messageId) {
    Map<String, Object> session = records.requireBatch(email, sessionId);
    Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null) throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    if (!mutableMessage(session, message))
      throw ApiException.conflict("이미 분석된 발언은 비활성화할 수 없습니다.");
    return Boolean.TRUE.equals(tx.execute(status -> {
      sessionDao.selectSessionForUpdate(sessionId);
      if (messageDao.deactivateOwnerMessage(email, sessionId, messageId) != 1)
        throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
      contexts.deactivateMessage(messageId);
      records.updateRequestedMemory(email, messageId, "", "");
      boolean deleted = sessionDao.deactivateEmptyOwnerSession(email, sessionId) == 1;
      if (deleted) contexts.deactivateSession(sessionId);
      return deleted;
    }));
  }

  // 본인 대화방의 저장된 AI 답변을 조회한다.
  public String assistantText(String email, Long sessionId, Long messageId) {
    records.requireBatch(email, sessionId);
    Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null) throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    String answer = JsonUtils.text(message.get("assistant_text"));
    if (answer.isBlank()) throw ApiException.conflict("아직 생성된 AI 답변이 없습니다.");
    return answer;
  }

  // 음성 인식 전에 본인 대화방인지 확인한다.
  public void requireConversation(String email, Long sessionId) {
    records.requireBatch(email, sessionId);
  }

  private boolean mutableMessage(Map<String, Object> session, Map<String, Object> message) {
    if (!"pending".equals(message.get("status"))) return false;
    Map<String, Object> analysis = JsonUtils.parseMap(json, session.get("analysis"));
    long ordinal = ((Number) message.get("pair_no")).longValue();
    if (ordinal <= JsonUtils.longValue(analysis.get("ownerAnalyzedThrough"))) return false;
    for (Object id : JsonUtils.list(analysis.get("processedSourceIds"))) {
      if (message.get("id").toString().equals(id.toString())) return false;
    }
    return true;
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
          true, true);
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
    return message(user, existing, requestedTopic, content, null);
  }

  public Map<String, Object> message(String user, Long existing, String requestedTopic,
      String content, Consumer<String> onDelta) {
    return message(user, existing, requestedTopic, content, onDelta, () -> false);
  }

  public Map<String, Object> message(String user, Long existing, String requestedTopic,
      String content, Consumer<String> onDelta, BooleanSupplier cancelled) {
    return message(user, existing, requestedTopic, content, List.of(), onDelta, cancelled);
  }

  public Map<String, Object> message(String user, Long existing, String requestedTopic,
      String content, List<String> suggestedQuestions, Consumer<String> onDelta, BooleanSupplier cancelled) {
    return message(user, existing, requestedTopic, content, suggestedQuestions, null, onDelta, cancelled);
  }

  public Map<String, Object> message(String user, Long existing, String requestedTopic,
      String content, List<String> suggestedQuestions, String selectedQuestion,
      Consumer<String> onDelta, BooleanSupplier cancelled) {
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
      input.put("suggestedQuestions", suggestedQuestions);
      input.put("selectedQuestion", selectedQuestion == null ? "" : selectedQuestion);
      if (existing != null)
        input.putAll(contexts.prepare(existing));
      try {
        input.put("pastUserStatements", memory.ownerRelated(user, existing, content));
      } catch (RuntimeException failure) {
        LoggerFactory.getLogger(OwnerConversationService.class).warn("owner_memory_search_failed", failure);
      }
      timing.mark("load_db_and_prepare_input");
      String instructions = Prompts.OWNER_REPLY_WITH_CLASSIFICATION;
      if (cancelled.getAsBoolean()) throw new CancellationException();
      Result result = onDelta == null
          ? ai.structured("answer", instructions, input,
              schemas.ownerReplyWithClassification())
          : ai.streamStructured("answer", instructions, input,
              schemas.ownerReplyWithClassification(), new AssistantTextStream(json, delta -> {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                onDelta.accept(delta);
              })::accept);
      timing.mark("answer_llm");
      if (cancelled.getAsBoolean()) throw new CancellationException();
      String reply = JsonUtils.text(result.data().get("assistant"));
      Validation.text(reply, 20000, "AI 응답");
      List<Object> turns = JsonUtils.array();
      Map<String, Object> turn = pair(content, reply);
      turn.put("classification", replyClassification(result));
      turn.put("requestedMemory", requestedMemory(result));
      turns.add(turn);
      timing.mark("validate_turns");
      if (cancelled.getAsBoolean()) throw new CancellationException();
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
          false, onDelta == null);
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
      boolean synthetic, boolean synchronizeContext) {
    try (Timing timing = new Timing("dialogue.store")) {
      String resolvedTopic = topic;
      String topicSource = target == null ? "" : JsonUtils.text(
          JsonUtils.parseMap(json, target.get("analysis")).get("topicSource"));
      boolean needsTopic = topic.isBlank() || "provisional".equals(topicSource)
          || (target != null && target.containsKey("stored_topic")
              && JsonUtils.text(target.get("stored_topic")).isBlank());
      if (needsTopic) {
        topicSource = "provisional";
        if (resolvedTopic.isBlank()) {
          String firstUserText = original.isEmpty()
              ? JsonUtils.text(JsonUtils.path(turns.getFirst(), "user"))
              : JsonUtils.text(original.getFirst().get("user_text"));
          String compact = firstUserText.strip().replaceAll("\\s+", " ");
          resolvedTopic = compact.substring(0, compact.offsetByCodePoints(0,
              Math.min(30, compact.codePointCount(0, compact.length()))));
        }
      }
      if (needsTopic && original.size() + turns.size() >= 10) {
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
        topicSource = "auto";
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
      final String storedTopicSource = topicSource;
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
              sessionDao.selectSessionForUpdate(batch);
              Map<String, Object> now = records.requireBatch(user, batch);
              List<Map<String, Object>> existingTurns = messageDao.selectAllSessionMessages(batch);
              if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                  || !Objects.equals(now.get("topic"), target.get("topic"))
                  || (!pipeline
                      && (!Objects.equals(now.get("status"), target.get("status"))
                          || !Objects.equals(now.get("analysis"), target.get("analysis"))))) {
                throw ApiException.conflict("대화 또는 분석이 변경되었습니다. 다시 추가해 주세요.");
              }
              Map<String, Object> checkpoint = new LinkedHashMap<>();
              Map<String, Object> previousDetails = JsonUtils.parseMap(json, now.get("analysis"));
              for (String field : List.of("processedEvidence", "turnCount", "ownerAnalyzedThrough", "topicSource"))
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
              if (!storedTopic.equals(JsonUtils.text(now.getOrDefault("stored_topic", now.get("topic"))))) {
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
              if (!automatic && !synthetic) {
                String remembered = JsonUtils.text(JsonUtils.path(turn, "requestedMemory"));
                if (!remembered.isBlank()) records.updateRequestedMemory(user, id, remembered,
                    JsonUtils.text(JsonUtils.path(turn, "classification", "level")));
              }
              createdIds.add(id.toString());
            }
            Map<String, Object> counted = JsonUtils.parseMap(json, records.requireBatch(user, batch).get("analysis"));
            counted.put("turnCount", n);
            if (!storedTopicSource.isBlank()) counted.put("topicSource", storedTopicSource);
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
      if (synchronizeContext) contexts.recorded(batch);
      timing.success();
      return batch;
    }
  }

  // 스트리밍 응답 저장 후 문맥 동기화와 자동 요약을 수행한다.
  public void synchronizeContext(Long sessionId) {
    contexts.recorded(sessionId);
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
