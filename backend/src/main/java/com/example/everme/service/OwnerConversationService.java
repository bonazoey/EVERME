package com.example.everme.service;

import com.example.everme.common.Log;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.CloneTools;
import com.example.everme.prompt.KnowledgePrompts;
import com.example.everme.support.KnowledgeToolSession;
import org.springframework.ai.tool.ToolCallback;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.AiUsage;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.Vectors;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.prompt.OwnerPrompts;
import com.example.everme.support.AssistantTextStream;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 사용자 대화 생성·입력·원문 저장·주제와 이력을 관리한다.
@Service
public class OwnerConversationService {
    private final ConversationKnowledgeService memory;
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
    private final ProfileDao profileDao;
    private final CloneTools cloneTools;
    @org.springframework.beans.factory.annotation.Value("${knowledge.owner-unified-enabled:true}")
    private boolean ownerUnifiedEnabled = true;

    public OwnerConversationService(SessionDao sessionDao, MessageDao messageDao, MemberDataService records,
            ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai,
            MessageWriter messages, ContextService contexts, ConversationKnowledgeService memory, ProfileDao profileDao,
            CloneTools cloneTools) {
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
        this.profileDao = profileDao;
        this.cloneTools = cloneTools;
    }

    // 최신 완료 평가에 저장된 추천 질문을 최대 3개 조회한다.
    public List<String> conversationStarters(String email) {
        List<String> questions = new ArrayList<>();
        CloneAssessments assessment = profileDao.selectLatestCloneAssessment(email);
        if (assessment != null) {
            for (CloneAssessmentDomains domain : profileDao.selectAllCloneAssessmentDomains(assessment.getId())) {
                if (domain.getMissingInformation() == null)
                    continue;
                for (Object item : domain.getMissingInformation()) {
                    if (!(item instanceof Map<?, ?> entry) || !"suggestedQuestion".equals(entry.get("type"))
                            || !(entry.get("text") instanceof String value))
                        continue;
                    String text = value.strip();
                    if (!text.isEmpty() && !questions.contains(text))
                        questions.add(text);
                    if (questions.size() == 3)
                        return questions;
                }
            }
        }
        return questions;
    }

    // 본인 대화방 제목을 변경한다.
    public void rename(String email, Sessions session) {
        Long sessionId = session.getSessionId();
        String title = session.getTopic();
        String trimmed = title == null ? "" : title.trim();
        if (trimmed.isEmpty() || trimmed.length() > 1000)
            throw ApiException.bad("대화 제목을 확인해 주세요.");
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

    public Map<String, Object> correctMessage(String email, SessionMessages message) {
        Validation.text(message.getUserText(), 8000, "메시지");
        return rewriteMessage(email, message.getSessionId(), message.getId(), message.getUserText(), false);
    }

    public Map<String, Object> regenerateMessage(String email, Long sessionId, Long messageId) {
        return rewriteMessage(email, sessionId, messageId, null, true);
    }

    private Map<String, Object> rewriteMessage(String email, Long sessionId, Long messageId,
            String requestedContent, boolean regenerate) {
        try (Log.Timing timing = Log.timing("owner.rewrite")) {
            Map<String, Object> result = rewriteMessageInternal(email, sessionId, messageId, requestedContent,
                    regenerate);
            timing.success();
            return result;
        }
    }

    private Map<String, Object> rewriteMessageInternal(String email, Long sessionId, Long messageId,
            String requestedContent, boolean regenerate) {
        records.requireMember(email);
        Map<String, Object> session = records.requireOwnerSession(email, sessionId);
        Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
        if (message == null)
            throw new ApiException(404, "메시지를 찾을 수 없습니다.");
        if (!mutableMessage(session, message))
            throw ApiException.conflict("이미 분석된 발언은 수정하거나 답변을 재생성할 수 없습니다.");
        String content = regenerate ? JsonUtils.text(message.get("user_text")) : requestedContent;
        Validation.text(content, 8000, "메시지");
        Map<String, Object> input = new LinkedHashMap<>(contexts.prepareBefore(sessionId, messageId));
        input.put("content", content);
        input.put("topic", JsonUtils.text(session.get("topic")));
        input.put("suggestedQuestions", List.of());
        input.put("selectedQuestion", "");
        String instructions = OwnerPrompts.OWNER_REPLY_WITH_CLASSIFICATION;
        if (regenerate) {
            input.put("previousAnswer", JsonUtils.text(message.get("assistant_text")));
            instructions += "\n" + OwnerPrompts.OWNER_REGENERATE;
        }
        Result result = ownerReply(email, sessionId, input, instructions, null, () -> false, true);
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
            vector = Vectors.format(ai.embed(List.of(MessageWriter.content(content, reply))).getFirst());
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(OwnerConversationService.class).warn("owner_correction_embedding_deferred",
                    failure);
        }
        String embedding = vector;
        tx.executeWithoutResult(status -> {
            records.lockMember(email);
            sessionDao.selectSessionForUpdate(sessionId);
            if (messageDao.updateOwnerMessageReply(email, sessionId, messageId, content, reply,
                    JsonUtils.text(message.get("user_text")), JsonUtils.text(message.get("assistant_text")),
                    JsonUtils.write(json, metadata), embedding) != 1)
                throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
            contexts.correctMessage(messageId, content, reply);
            records.updateRequestedMemory(email, messageId, requestedMemory(result),
                    JsonUtils.text(classification.get("level")));
        });
        return batch(email, sessionId);
    }

    private String requestedMemory(Result result) {
        String value = JsonUtils.text(result.data().get("requestedMemory")).strip();
        if (value.length() > 8000)
            throw ApiException.invalid("기억할 내용이 너무 깁니다.");
        return value;
    }

    private Map<String, Object> replyClassification(Result result) {
        Map<String, Object> classification = JsonUtils.map(result.data().get("userMessageClassification"));
        String level = JsonUtils.text(classification.get("level"));
        if (!List.of("L1", "L2", "L3", "L4").contains(level))
            throw ApiException.invalid("사용자 메시지의 공개 등급 판정이 올바르지 않습니다.");
        String reason = JsonUtils.text(classification.get("reason"));
        Validation.text(reason, 1000, "공개 등급 판정 이유");
        return Map.of("level", level, "reason", reason, "source", "model");
    }

    public boolean deactivateMessage(String email, Long sessionId, Long messageId) {
        Map<String, Object> session = records.requireOwnerSession(email, sessionId);
        Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
        if (message == null)
            throw new ApiException(404, "메시지를 찾을 수 없습니다.");
        if (!mutableMessage(session, message))
            throw ApiException.conflict("이미 분석된 발언은 비활성화할 수 없습니다.");
        return Boolean.TRUE.equals(tx.execute(status -> {
            sessionDao.selectSessionForUpdate(sessionId);
            if (messageDao.deactivateOwnerMessage(email, sessionId, messageId) != 1)
                throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
            contexts.deactivateMessage(messageId);
            records.updateRequestedMemory(email, messageId, "", "");
            boolean deleted = sessionDao.deactivateEmptyOwnerSession(email, sessionId) == 1;
            if (deleted)
                contexts.deactivateSession(sessionId);
            return deleted;
        }));
    }

    // 본인 대화방의 저장된 AI 답변을 조회한다.
    public String assistantText(String email, Long sessionId, Long messageId) {
        records.requireOwnerSession(email, sessionId);
        Map<String, Object> message = messageDao.selectOwnerMessage(email, sessionId, messageId);
        if (message == null)
            throw new ApiException(404, "메시지를 찾을 수 없습니다.");
        String answer = JsonUtils.text(message.get("assistant_text"));
        if (answer.isBlank())
            throw ApiException.conflict("아직 생성된 AI 답변이 없습니다.");
        return answer;
    }

    // 음성 인식 전에 본인 대화방인지 확인한다.
    public void requireConversation(String email, Long sessionId) {
        records.requireOwnerSession(email, sessionId);
    }

    private boolean mutableMessage(Map<String, Object> session, Map<String, Object> message) {
        if (!"pending".equals(message.get("status")))
            return false;
        Map<String, Object> analysis = JsonUtils.parseMap(json, session.get("analysis"));
        long ordinal = ((Number) message.get("pair_no")).longValue();
        if (ordinal <= JsonUtils.longValue(analysis.get("ownerAnalyzedThrough")))
            return false;
        for (Object id : JsonUtils.list(analysis.get("processedSourceIds"))) {
            if (message.get("id").toString().equals(id.toString()))
                return false;
        }
        return true;
    }

    private static Map<String, Object> pair(Object user, Object assistant) {
        Map<String, Object> turn = JsonUtils.object();
        turn.put("user", user);
        turn.put("assistant", assistant);
        return turn;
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
        try (Log.Timing timing = Log.timing("dialogue.message")) {
            Instant receivedAt = Instant.now();
            Validation.text(content, 8000, "메시지");
            records.requireMember(user);
            Map<String, Object> target = existing == null ? null : records.requireOwnerSession(user, existing);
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
            timing.mark("load_db_and_prepare_input");
            String instructions = OwnerPrompts.OWNER_REPLY_WITH_CLASSIFICATION;
            if (cancelled.getAsBoolean())
                throw new CancellationException();
            Result result = ownerReply(user, existing, input, instructions, onDelta, cancelled, false);
            timing.mark("answer_llm");
            if (cancelled.getAsBoolean())
                throw new CancellationException();
            String reply = JsonUtils.text(result.data().get("assistant"));
            Validation.text(reply, 20000, "AI 응답");
            List<Object> turns = JsonUtils.array();
            Map<String, Object> turn = pair(content, reply);
            turn.put("classification", replyClassification(result));
            turn.put("requestedMemory", requestedMemory(result));
            turns.add(turn);
            timing.mark("validate_turns");
            if (cancelled.getAsBoolean())
                throw new CancellationException();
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
        try (Log.Timing timing = Log.timing("dialogue.store")) {
            String resolvedTopic = topic;
            String topicSource = target == null ? ""
                    : JsonUtils.text(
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
            if (needsTopic && original.size() + turns.size() >= 3) {
                Map<String, Object> input = new LinkedHashMap<>();
                List<Object> first = JsonUtils.childList(input, "turns");
                for (Map<String, Object> turn : original) {
                    if (first.size() == 3) {
                        break;
                    }
                    first.add(pair(turn.get("user_text"), turn.get("assistant_text")));
                }
                for (Object turn : turns) {
                    if (first.size() == 3) {
                        break;
                    }
                    first.add(turn);
                }
                Result inferred = ai.structured(
                        "summary",
                        OwnerPrompts.OWNER_CHAT_TITLE,
                        input,
                        schemas.object(Map.of("topic", schemas.string())));
                resolvedTopic = JsonUtils.text(inferred.data().get("topic")).strip();
                Validation.text(resolvedTopic, 20, "자동 확정 주제");
                if (resolvedTopic.codePointCount(0, resolvedTopic.length()) < 5)
                    throw ApiException.invalid("자동 확정 주제는 5~20자로 작성해야 합니다.");
                topicSource = "auto";
            }
            timing.mark("infer_topic_if_required");
            List<float[]> preparedVectors;
            try {
                List<String> texts = new ArrayList<>();
                for (Object turn : turns) {
                    texts.add(MessageWriter.content(JsonUtils.text(JsonUtils.path(turn, "user")),
                            JsonUtils.text(JsonUtils.path(turn, "assistant"))));
                }
                preparedVectors = ai.embed(texts);
            } catch (ApiException failure) {
                LoggerFactory.getLogger(OwnerConversationService.class)
                        .warn(
                                "lab_embedding_deferred ownerEmail={} pairCount={} reason={}",
                                user,
                                turns.size(),
                                failure.getMessage());
                preparedVectors = new ArrayList<>(Collections.nCopies(turns.size(), null));
            }
            timing.mark("prepare_embeddings");
            final List<float[]> turnVectors = preparedVectors;
            if (turnVectors.size() != turns.size())
                throw ApiException.invalid("대화 임베딩 개수가 다릅니다.");
            final String storedTopic = resolvedTopic;
            final String storedTopicSource = topicSource;
            Long batch = existing == null ? records.nextId("sessions", "session_id") : existing;
            tx.executeWithoutResult(
                    s -> {
                        Map<String, Object> current = records.lockMember(user);
                        int n = 0;
                        if (existing == null) {
                            sessionDao.insertOwnerSession(batch, user, storedTopic);
                        } else {
                            sessionDao.selectSessionForUpdate(batch);
                            Map<String, Object> now = records.requireOwnerSession(user, batch);
                            List<Map<String, Object>> existingTurns = messageDao.selectAllSessionMessages(batch);
                            if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                                    || !Objects.equals(now.get("topic"), target.get("topic"))
                                    || !Objects.equals(now.get("status"), target.get("status"))
                                    || !Objects.equals(now.get("analysis"), target.get("analysis"))) {
                                throw ApiException.conflict("대화 또는 분석이 변경되었습니다. 다시 추가해 주세요.");
                            }
                            Map<String, Object> checkpoint = new LinkedHashMap<>();
                            Map<String, Object> previousDetails = JsonUtils.parseMap(json, now.get("analysis"));
                            for (String field : List.of("processedEvidence", "turnCount", "ownerAnalyzedThrough",
                                    "topicSource"))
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
                            if (!storedTopic
                                    .equals(JsonUtils.text(now.getOrDefault("stored_topic", now.get("topic"))))) {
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
                                    Map.of("requestedMemory", JsonUtils.text(JsonUtils.path(turn, "requestedMemory"))),
                                    JsonUtils.map(JsonUtils.path(turn, "classification")));
                            if (!automatic && !synthetic) {
                                String remembered = JsonUtils.text(JsonUtils.path(turn, "requestedMemory"));
                                if (!remembered.isBlank())
                                    records.updateRequestedMemory(user, id, remembered,
                                            JsonUtils.text(JsonUtils.path(turn, "classification", "level")));
                            }
                            createdIds.add(id.toString());
                        }
                        Map<String, Object> counted = JsonUtils.parseMap(json,
                                records.requireOwnerSession(user, batch).get("analysis"));
                        counted.put("turnCount", n);
                        if (!storedTopicSource.isBlank())
                            counted.put("topicSource", storedTopicSource);
                        sessionDao.updateSessionAnalysis(batch, JsonUtils.write(json, counted));
                        memory.retain(user, user, "owner");

                    });
            timing.mark("db_transaction");
            if (synchronizeContext)
                contexts.recorded(batch);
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
        List<QueryResponse.Session> sessions = new ArrayList<>();
        for (Map<String, Object> row : sessionDao.selectAllOwnerSessions(user)) {
            sessions.add(QueryResponse.Session.from(row));
        }
        return sessions;
    }

    // 세션의 원문과 분석 초안을 조회한다.
    public Map<String, Object> batch(String user, Long batch) {
        Map<String, Object> row = records.requireOwnerSession(user, batch);
        Map<String, Object> r = new LinkedHashMap<>(row);
        r.put("analysis", JsonUtils.parse(json, row.get("analysis")));
        r.put("turns", messageDao.selectAllSessionMessages(batch));
        return r;
    }

    // 통합 경로는 검색 종료 응답을 따로 생성하지 않고 기존 응답 계약으로 변환한다.
    private Result ownerReply(String owner, Long currentSession, Map<String, Object> request, String instructions,
            Consumer<String> onDelta, BooleanSupplier cancelled, boolean excludeCurrentSession) {
        if (!ownerUnifiedEnabled || !memory.enabled()) {
            try {
                request.put("pastUserStatements",
                        searchForOwner(owner, currentSession, request, cancelled, excludeCurrentSession));
            } catch (CancellationException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                LoggerFactory.getLogger(getClass()).warn("owner_memory_search_failed", failure);
            }
            if (cancelled.getAsBoolean())
                throw new CancellationException();
            if (onDelta == null)
                return ai.structured("answer", instructions, request, schemas.ownerReplyWithClassification());
            return ai.streamStructured("answer", instructions, request, schemas.ownerReplyWithClassification(),
                    new AssistantTextStream(json, delta -> {
                        if (cancelled.getAsBoolean())
                            throw new CancellationException();
                        com.example.everme.common.Log.firstText();
                        onDelta.accept(delta);
                    })::accept);
        }
        try (Log.Timing timing = Log.timing("owner.knowledge_answer")) {
            long start = System.nanoTime(), inputTokens = 0, outputTokens = 0, cachedTokens = 0;
            KnowledgeToolSession session = cloneTools.knowledgeSession(owner, owner, currentSession, 4, false);
            com.example.everme.support.KnowledgeResults evidence = new com.example.everme.support.KnowledgeResults();
            List<Object> input = new ArrayList<>();
            input.add(Map.of("role", "user", "content", JsonUtils.write(json, request)));
            String prompt = instructions + "\n" + KnowledgePrompts.OWNER_UNIFIED;
            for (int step = 0; step < 7; step++) {
                if (cancelled.getAsBoolean())
                    throw new CancellationException();
                Map<String, ToolCallback> callbacks = step < 6 && !session.exhausted() ? session.tools() : Map.of();
                List<Map<String, Object>> descriptors = new ArrayList<>();
                for (ToolCallback callback : callbacks.values())
                    descriptors.add(cloneTools.descriptor(callback));
                AssistantTextStream stream = new AssistantTextStream(json, delta -> {
                    if (cancelled.getAsBoolean())
                        throw new CancellationException();
                    com.example.everme.common.Log.firstText();
                    if (onDelta != null)
                        onDelta.accept(delta);
                });
                List<Object> compact = com.example.everme.support.KnowledgeResults.compact(json, input);
                Map<String, Object> response = onDelta == null
                        ? ai.respond(prompt, compact, schemas.ownerKnowledgeReply(), descriptors)
                        : ai.streamRespond(prompt, compact, schemas.ownerKnowledgeReply(), descriptors, stream::accept,
                                cancelled);
                if (cancelled.getAsBoolean())
                    throw new CancellationException();
                if (!"completed".equals(response.get("status")))
                    throw ApiException.invalid("검색·답변 응답이 완료되지 않았습니다.");
                inputTokens += JsonUtils.longValue(JsonUtils.path(response, "usage", "input_tokens"));
                outputTokens += JsonUtils.longValue(JsonUtils.path(response, "usage", "output_tokens"));
                cachedTokens += JsonUtils
                        .longValue(JsonUtils.path(response, "usage", "input_tokens_details", "cached_tokens"));
                List<Object> outputs = JsonUtils.list(response.get("output"));
                boolean called = false;
                for (Object output : outputs)
                    if ("function_call".equals(JsonUtils.path(output, "type")))
                        called = true;
                if (!called) {
                    Map<String, Object> answer = new LinkedHashMap<>(
                            com.example.everme.ai.OpenAiClient.output(json, response));
                    validateOwnerAnswer(answer);
                    List<Object> selected = JsonUtils.list(answer.remove("selectedMessageIds"));
                    evidence.validate(selected);
                    evidence.log(selected.size());
                    if (onDelta == null)
                        com.example.everme.common.Log.firstText();
                    LoggerFactory.getLogger(getClass()).info("owner_evidence req={} selectedMessageIds={}",
                            com.example.everme.common.Log.requestNumber(), selected);
                    timing.success();
                    return new Result(answer, JsonUtils.text(ai.models().get("answer")), inputTokens, outputTokens,
                            (System.nanoTime() - start) / 1_000_000, cachedTokens, 0);
                }
                input.addAll(outputs);
                for (Object value : outputs) {
                    Map<String, Object> output = JsonUtils.map(value);
                    if (!"function_call".equals(output.get("type")))
                        continue;
                    if (cancelled.getAsBoolean())
                        throw new CancellationException();
                    ToolCallback callback = callbacks.get(JsonUtils.text(output.get("name")));
                    if (callback == null)
                        throw ApiException.invalid("허용되지 않은 검색 도구입니다.");
                    Object parsed = JsonUtils.parse(json, callback.call(JsonUtils.text(output.get("arguments"))));
                    if (excludeCurrentSession && currentSession != null && parsed instanceof List<?>) {
                        List<Object> filtered = new ArrayList<>();
                        for (Object item : JsonUtils.list(parsed))
                            if (!currentSession.toString().equals(JsonUtils.text(JsonUtils.path(item, "sessionId"))))
                                filtered.add(item);
                        parsed = filtered;
                    }
                    evidence.add(parsed, excludeCurrentSession ? currentSession : null);
                    input.add(Map.of("type", "function_call_output", "call_id", JsonUtils.text(output.get("call_id")),
                            "output", JsonUtils.write(json, parsed)));
                }
            }
            throw ApiException.invalid("답변 생성 단계를 완료하지 못했습니다.");
        }
    }

    // 공급자가 구조화 출력을 위반해도 저장 전 기존 필드와 근거 배열을 검증한다.
    private void validateOwnerAnswer(Map<String, Object> answer) {
        if (!(answer.get("assistant") instanceof String) || !(answer.get("requestedMemory") instanceof String)
                || !(answer.get("selectedMessageIds") instanceof List<?>))
            throw ApiException.invalid("owner 응답 형식이 올바르지 않습니다.");
        Map<String, Object> classification = JsonUtils.map(answer.get("userMessageClassification"));
        if (!List.of("L1", "L2", "L3", "L4").contains(JsonUtils.text(classification.get("level")))
                || !(classification.get("reason") instanceof String))
            throw ApiException.invalid("메시지 분류가 올바르지 않습니다.");
        if (answer.size() != 4)
            throw ApiException.invalid("owner 응답에 허용되지 않은 필드가 있습니다.");
    }

    // 도구 탐색 뒤 기존 구조화·스트리밍 생성기로 답해 응답 계약을 보존한다.
    private List<Object> searchForOwner(String owner, Long currentSession, Map<String, Object> request,
            BooleanSupplier cancelled, boolean excludeCurrentSession) {
        List<Object> records = new ArrayList<>();
        com.example.everme.support.KnowledgeResults unique = new com.example.everme.support.KnowledgeResults();
        if (!memory.enabled()) {
            records.addAll(memory.ownerRelated(owner, currentSession, JsonUtils.text(request.get("content"))));
            return records;
        }
        KnowledgeToolSession session = cloneTools.knowledgeSession(owner, owner, currentSession, 4, false);
        List<Object> input = new ArrayList<>();
        input.add(Map.of("role", "user", "content", JsonUtils.write(json, request)));
        for (int step = 0; step < 6 && !session.exhausted(); step++) {
            if (cancelled.getAsBoolean())
                throw new CancellationException();
            List<Map<String, Object>> descriptors = new ArrayList<>();
            for (ToolCallback callback : session.tools().values())
                descriptors.add(cloneTools.descriptor(callback));
            Map<String, Object> response = ai.respond(KnowledgePrompts.OWNER_SEARCH,
                    com.example.everme.support.KnowledgeResults.compact(json, input),
                    schemas.object(Map.of("done", Map.of("type", "boolean"))), descriptors);
            if (!"completed".equals(response.get("status")))
                throw ApiException.invalid("검색 계획 응답이 완료되지 않았습니다.");
            boolean called = false;
            List<Object> outputs = JsonUtils.list(response.get("output"));
            input.addAll(outputs);
            for (Object value : outputs) {
                Map<String, Object> output = JsonUtils.map(value);
                if (!"function_call".equals(output.get("type")))
                    continue;
                called = true;
                if (cancelled.getAsBoolean())
                    throw new CancellationException();
                ToolCallback callback = session.tools().get(JsonUtils.text(output.get("name")));
                if (callback == null)
                    throw ApiException.invalid("허용되지 않은 검색 도구입니다.");
                String data = callback.call(JsonUtils.text(output.get("arguments")));
                input.add(Map.of("type", "function_call_output", "call_id", JsonUtils.text(output.get("call_id")),
                        "output", data));
                try {
                    Object parsed = json.readValue(data, Object.class);
                    if ("getAnalysisProfile".equals(output.get("name")))
                        records.add(Map.of("profileInferenceOnly", parsed));
                    unique.add(parsed, excludeCurrentSession ? currentSession : null);
                } catch (java.io.IOException failure) {
                    throw ApiException.invalid("검색 도구 결과를 읽지 못했습니다.");
                }
            }
            if (!called)
                break;
        }
        records.addAll(unique.records());
        unique.log(0);
        return records;
    }

}
