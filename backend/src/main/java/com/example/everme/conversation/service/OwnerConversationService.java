package com.example.everme.conversation.service;

import com.example.everme.clone.service.AssessmentService;
import com.example.everme.member.service.MemberDataService;

import com.example.everme.ai.OpenAiClient;

import com.example.everme.conversation.support.KnowledgeResults;

import java.time.Instant;
import com.example.everme.conversation.support.ActiveConversationStream;
import com.example.everme.conversation.support.OwnerStreamEvents;
import com.example.everme.conversation.support.StreamingAnswerAudio;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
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
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.AiUsage;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.conversation.support.CloneTools;
import com.example.everme.conversation.prompt.KnowledgePrompts;
import com.example.everme.conversation.support.KnowledgeToolSession;
import com.example.everme.conversation.support.SearchPlan;
import org.springframework.ai.tool.ToolCallback;
import com.example.everme.common.Vectors;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.clone.dao.ProfileDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.clone.entity.CloneAssessmentDomains;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.conversation.prompt.OwnerPrompts;
import com.example.everme.conversation.support.AssistantTextStream;
import com.example.everme.conversation.support.MessageWriter;
import com.example.everme.conversation.support.ConversationTitles;
import com.example.everme.common.TextValidation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 사용자 대화·원문 저장과 스트리밍 실행·취소·음성 전달·후속 문맥 동기화를 관리한다.
@Service
public class OwnerConversationService {
  // 상수
  private static final Logger log = LoggerFactory.getLogger(OwnerConversationService.class);

  // 필드
  // DB 접근
  private final SessionsDao sessionsDao;
  private final SessionMessagesDao sessionMessagesDao;
  private final ProfileDao profileDao;
  // 회원·대화방 조회와 문맥·지식 검색·평가·음성 서비스
  private final MemberDataService memberDataService;
  private final ContextService contextService;
  private final ConversationKnowledgeService conversationKnowledgeService;
  private final AssessmentService assessmentService;
  private final OwnerAudioService audioService;
  // AI 호출·출력 스키마·검색 도구
  private final Ai ai;
  private final AiSchemas schemas;
  private final CloneTools cloneTools;
  // 첫 3쌍으로 대화 제목을 생성한다.
  private final ConversationTitles titles;
  // 원문 저장·JSON 변환·트랜잭션
  private final MessageWriter messages;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  // 진행 중인 스트리밍 요청 ID → 실행 스레드·취소 상태
  private final ConcurrentHashMap<UUID, ActiveConversationStream> activeStreams = new ConcurrentHashMap<>();

  // 생성자
  public OwnerConversationService(SessionsDao sessionsDao, SessionMessagesDao sessionMessagesDao, MemberDataService memberDataService,
      ObjectMapper json, TransactionTemplate tx, AiSchemas schemas, Ai ai, ConversationTitles titles, MessageWriter messages,
      ContextService contextService, ConversationKnowledgeService conversationKnowledgeService, ProfileDao profileDao,
      OwnerAudioService audioService, AssessmentService assessmentService,
      CloneTools cloneTools) {
    this.cloneTools = cloneTools;
    this.audioService = audioService;
    this.assessmentService = assessmentService;
    this.conversationKnowledgeService = conversationKnowledgeService;
    this.sessionsDao = sessionsDao;
    this.sessionMessagesDao = sessionMessagesDao;
    this.memberDataService = memberDataService;
    this.json = json;
    this.tx = tx;
    this.schemas = schemas;
    this.ai = ai;
    this.titles = titles;
    this.messages = messages;
    this.contextService = contextService;
    this.profileDao = profileDao;
  }

  // 최신 완료 평가에 저장된 추천 질문을 모두 조회한다.
  public List<Map<String, String>> getSuggestedQuestions(String email) {
    List<Map<String, String>> questions = new ArrayList<>();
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
          Map<String, String> question = Map.of("domain", domain.getDomain(), "text", text);
          if (!text.isEmpty() && !questions.contains(question))
            questions.add(question);
        }
      }
    }
    return questions;
  }

  // 본인 대화방 제목을 변경한다. 제목의 빈 값·길이는 TitleRequest(@NotBlank, @Size)에서 검증한다.
  public void rename(String email, Sessions session) {
    // 소유자는 요청 값이 아니라 인증된 회원으로 정한다.
    session.setOwnerEmail(email);
    session.setTopic(session.getTopic().trim());
    if (sessionsDao.updateOwnerSessionTopic(session) == 0) {
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    }
  }

  // 논리 삭제: 본인 대화방을 비활성화하고 대화 문맥에서도 제외한다.
  public void deactivate(String email, Long sessionId) {
    tx.executeWithoutResult(status -> {
      if (sessionsDao.deleteOwnerSession(ownerSession(email, sessionId, null)) == 0)
        throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      contextService.deactivateSession(sessionId);
    });
  }

  // 정정·재생성 공통 처리: 해당 발언 이전 문맥으로 답변을 다시 만들고 원문·임베딩·기억 요청을 함께 갱신한다.
  // 분석에 이미 반영된 발언은 바꾸지 않으며, 그사이 메시지가 바뀌었으면 충돌로 거절한다.
  // 답변은 onDelta로 스트리밍하고, 저장 전에 취소되면 아무것도 바꾸지 않는다.
  private Map<String, Object> rewriteMessage(String email, Long sessionId, Long messageId,
      String requestedContent, boolean regenerate, Consumer<String> onDelta, BooleanSupplier cancelled) {
    Map<String, Object> member = memberDataService.requireMember(email);
    Map<String, Object> session = memberDataService.requireOwnerSession(email, sessionId);
    Map<String, Object> message = sessionMessagesDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null)
      throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    if (!mutableMessage(session, message))
      throw ApiException.conflict("이미 분석된 발언은 수정하거나 답변을 재생성할 수 없습니다.");
    String content = regenerate ? JsonUtils.text(message.get("user_text")) : requestedContent;
    TextValidation.text(content, 8000, "메시지");
    Map<String, Object> input = new LinkedHashMap<>(contextService.prepareContextBeforeMessage(sessionId, messageId));
    input.put("memberInformation", JsonUtils.parseMap(json, member.get("information")));
    input.put("content", content);
    input.put("topic", JsonUtils.text(session.get("topic")));
    input.put("suggestedQuestions", List.of());
    input.put("selectedQuestion", "");
    String instructions = OwnerPrompts.OWNER_REPLY_WITH_CLASSIFICATION;
    if (regenerate) {
      input.put("previousAnswer", JsonUtils.text(message.get("assistant_text")));
      instructions += "\n" + OwnerPrompts.OWNER_REGENERATE;
    }
    if (cancelled.getAsBoolean())
      throw new CancellationException();
    Result result = ownerReply(email, sessionId, input, instructions, onDelta, cancelled, true);
    if (cancelled.getAsBoolean())
      throw new CancellationException();
    String reply = JsonUtils.text(result.data().get("assistant"));
    TextValidation.modelText(reply, 20000, "AI 응답");
    Map<String, Object> classification = replyClassification(result);
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("user_text", content);
    metadata.put("assistant_text", reply);
    metadata.put("classification", classification);
    metadata.put("access_level", Integer.parseInt(JsonUtils.text(classification.get("level")).substring(1)));
    // response는 통째로 교체되므로 첫 발언 전 추천 질문을 새 response에 다시 담아 보존한다.
    Map<String, Object> response = new LinkedHashMap<>(result.data());
    String openingQuestion = JsonUtils.text(message.get("opening_question"));
    if (!openingQuestion.isBlank())
      response.put("openingQuestion", openingQuestion);
    metadata.put("response", response);
    metadata.put("edited_at", Instant.now().toString());
    metadata.put("assistant_received_at", Instant.now().toString());
    String vector = null;
    try {
      // 정정 후에도 content 컬럼과 같은 문장을 임베딩한다.
      vector = Vectors.format(ai.embed(List.of(MessageWriter.formatConversationContent(openingQuestion, content, reply))).getFirst());
    } catch (RuntimeException failure) {
      log.warn("owner_correction_embedding_deferred", failure);
    }
    SessionMessages corrected = new SessionMessages();
    corrected.setId(messageId);
    corrected.setSessionId(sessionId);
    corrected.setUserText(content);
    corrected.setAssistantText(reply);
    corrected.setMetadata(JsonUtils.write(json, metadata));
    corrected.setEmbedding(vector);
    if (cancelled.getAsBoolean())
      throw new CancellationException();
    tx.executeWithoutResult(status -> {
      memberDataService.lockMember(email);
      sessionsDao.selectSessionForUpdate(sessionId);
      // 이전 원문이 그대로일 때만 갱신해 동시에 바뀐 발언을 덮어쓰지 않는다.
      if (sessionMessagesDao.updateOwnerMessageReply(email, corrected,
          JsonUtils.text(message.get("user_text")), JsonUtils.text(message.get("assistant_text"))) != 1)
        throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
      contextService.correctMessage(messageId, content, reply);
      memberDataService.updateRequestedMemory(email, messageId, requestedMemory(result),
          JsonUtils.text(classification.get("level")));
      // 저장 도중 취소됐으면 커밋하지 않고 롤백한다.
      if (cancelled.getAsBoolean())
        throw new CancellationException();
    });
    return getConversation(email, sessionId);
  }

  // 사용자가 "기억해 줘"라고 요청한 내용을 답변 결과에서 꺼낸다. 없으면 빈 문자열이다.
  private String requestedMemory(Result result) {
    String value = JsonUtils.text(result.data().get("requestedMemory")).strip();
    if (value.length() > 8000)
      throw ApiException.badGateway("기억할 내용이 너무 깁니다.");
    return value;
  }

  // 모델이 판정한 사용자 발언의 공개 등급(L1~L4)과 이유를 검증해 저장 형식으로 만든다.
  private Map<String, Object> replyClassification(Result result) {
    Map<String, Object> classification = JsonUtils.map(result.data().get("userMessageClassification"));
    String level = JsonUtils.text(classification.get("level"));
    if (!List.of("L1", "L2", "L3", "L4").contains(level))
      throw ApiException.badGateway("사용자 메시지의 공개 등급 판정이 올바르지 않습니다.");
    String reason = JsonUtils.text(classification.get("reason"));
    TextValidation.modelText(reason, 1000, "공개 등급 판정 이유");
    return Map.of("level", level, "reason", reason, "source", "model");
  }

  // 논리 삭제: 분석 전 메시지를 비활성화하고 기억 요청을 지운다. 대화방이 비면 대화방도 비활성화하고 true를 반환한다.
  public boolean deactivateMessage(String email, Long sessionId, Long messageId) {
    Map<String, Object> session = memberDataService.requireOwnerSession(email, sessionId);
    Map<String, Object> message = sessionMessagesDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null)
      throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    if (!mutableMessage(session, message))
      throw ApiException.conflict("이미 분석된 발언은 비활성화할 수 없습니다.");
    return Boolean.TRUE.equals(tx.execute(status -> {
      sessionsDao.selectSessionForUpdate(sessionId);
      SessionMessages target = new SessionMessages();
      target.setId(messageId);
      target.setSessionId(sessionId);
      if (sessionMessagesDao.deleteOwnerMessage(email, target) != 1)
        throw ApiException.conflict("메시지가 변경되었습니다. 다시 시도해 주세요.");
      contextService.deactivateMessage(messageId);
      memberDataService.updateRequestedMemory(email, messageId, "", "");
      boolean deleted = sessionsDao.deleteEmptyOwnerSession(ownerSession(email, sessionId, null)) == 1;
      if (deleted)
        contextService.deactivateSession(sessionId);
      return deleted;
    }));
  }

  // 본인 대화방의 저장된 AI 답변을 조회한다.
  public String getAssistantText(String email, Long sessionId, Long messageId) {
    memberDataService.requireOwnerSession(email, sessionId);
    Map<String, Object> message = sessionMessagesDao.selectOwnerMessage(email, sessionId, messageId);
    if (message == null)
      throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    String answer = JsonUtils.text(message.get("assistant_text"));
    if (answer.isBlank())
      throw ApiException.conflict("아직 생성된 AI 답변이 없습니다.");
    return answer;
  }

  // 분석 대기 상태이고 분석 체크포인트에 포함되지 않은 메시지만 수정·삭제할 수 있다.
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

  // 사용자 발언과 AI 답변 한 쌍을 만든다.
  private static Map<String, Object> pair(Object user, Object assistant) {
    Map<String, Object> turn = JsonUtils.object();
    turn.put("user", user);
    turn.put("assistant", assistant);
    return turn;
  }

  // 사용자 발언의 스트리밍 답변을 생성하고 원문을 저장한다.
  public Map<String, Object> generateAndSaveReply(String user, Long existing,
      String content, List<String> suggestedQuestions, String selectedQuestion,
      Consumer<String> onDelta, BooleanSupplier cancelled) {
    try (Log.Timing timing = Log.timing("dialogue.message")) {
      Instant receivedAt = Instant.now();
      // content의 빈 값·길이는 MessageRequest(@NotBlank, @Size)에서 검증한다.
      Map<String, Object> member = memberDataService.requireMember(user);
      // 새 대화면 기존 대화방·주제·원문이 없다.
      Map<String, Object> target = null;
      String topic = "";
      List<Map<String, Object>> original = List.of();
      if (existing != null) {
        target = memberDataService.requireOwnerSession(user, existing);
        topic = JsonUtils.text(target.get("topic"));
        original = sessionMessagesDao.selectAllSessionMessages(existing);
      }
      if (topic.length() > 1000) {
        throw ApiException.badRequest("주제를 확인해 주세요.");
      }
      // 첫 발언 때 미리 만든 빈 대화방은 새 대화와 같은 입력(빈 주제·문맥 없음)으로 답한다.
      boolean firstTurn = original.isEmpty();
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("memberInformation", JsonUtils.parseMap(json, member.get("information")));
      input.put("topic", firstTurn ? "" : topic);
      input.put("content", content);
      input.put("suggestedQuestions", suggestedQuestions);
      input.put("selectedQuestion", Objects.requireNonNullElse(selectedQuestion, ""));
      if (!firstTurn)
        input.putAll(contextService.prepareConversationContext(existing));
      timing.mark("load_db_and_prepare_input");
      String instructions = OwnerPrompts.OWNER_REPLY_WITH_CLASSIFICATION;
      if (cancelled.getAsBoolean())
        throw new CancellationException();
      Result result = ownerReply(user, existing, input, instructions, onDelta, cancelled, false);
      timing.mark("answer_llm");
      if (cancelled.getAsBoolean())
        throw new CancellationException();
      String reply = JsonUtils.text(result.data().get("assistant"));
      TextValidation.modelText(reply, 20000, "AI 응답");
      List<Object> turns = JsonUtils.array();
      Map<String, Object> turn = pair(content, reply);
      turn.put("classification", replyClassification(result));
      turn.put("requestedMemory", requestedMemory(result));
      // 새 대화의 첫 발언이면 사용자가 고른 추천 질문을 AI의 첫 말로 함께 저장한다. 빈 질문은 respond에서 null로 바꾼다.
      if (firstTurn && selectedQuestion != null) {
        turn.put("openingQuestion", selectedQuestion);
      }
      turns.add(turn);
      timing.mark("validate_turns");
      if (cancelled.getAsBoolean())
        throw new CancellationException();
      Long batch = storeTurns(user, topic, existing, target, original, turns, receivedAt, Instant.now(), cancelled);
      timing.mark("store_turns_including_topic");
      Map<String, Object> response = getConversation(user, batch);
      response.put("metrics", AiUsage.metrics(result));
      timing.mark("read_response_from_db");
      timing.success();
      return response;
    }
  }

  // 주제를 확정하고 실제 사용자 대화 원문과 분석 체크포인트를 함께 저장한다.
  private Long storeTurns(
      String user,
      String topic,
      Long existing,
      Map<String, Object> target,
      List<Map<String, Object>> original,
      List<Object> turns,
      Instant receivedAt,
      Instant answeredAt,
      BooleanSupplier cancelled) {
    try (Log.Timing timing = Log.timing("dialogue.store")) {
      String resolvedTopic = topic;
      String topicSource = "";
      if (target != null) {
        topicSource = JsonUtils.text(JsonUtils.parseMap(json, target.get("analysis")).get("topicSource"));
      }
      boolean needsTopic = topic.isBlank() || "provisional".equals(topicSource)
          || (target != null && target.containsKey("stored_topic")
              && JsonUtils.text(target.get("stored_topic")).isBlank());
      if (needsTopic) {
        topicSource = "provisional";
        if (resolvedTopic.isBlank()) {
          // 저장된 원문이 없으면 이번 요청의 첫 쌍을 기준으로 한다.
          String firstUserText;
          String firstOpeningQuestion;
          if (original.isEmpty()) {
            firstUserText = JsonUtils.text(JsonUtils.path(turns.getFirst(), "user"));
            firstOpeningQuestion = JsonUtils.text(JsonUtils.path(turns.getFirst(), "openingQuestion"));
          } else {
            firstUserText = JsonUtils.text(original.getFirst().get("user_text"));
            firstOpeningQuestion = openingQuestion(original.getFirst());
          }
          resolvedTopic = provisionalTopic(firstUserText, firstOpeningQuestion);
        }
      }
      if (needsTopic && original.size() + turns.size() >= 3) {
        List<Object> titleTurns = new ArrayList<>();
        for (Map<String, Object> turn : original) {
          if (titleTurns.size() == 3)
            break;
          Map<String, Object> titleTurn = pair(turn.get("user_text"), turn.get("assistant_text"));
          // 첫 쌍이 추천 질문에 대한 답이면 제목 생성 입력에 질문을 함께 넘긴다.
          String titleOpeningQuestion = titleTurns.isEmpty() ? openingQuestion(turn) : "";
          if (!titleOpeningQuestion.isBlank())
            titleTurn.put("openingQuestion", titleOpeningQuestion);
          titleTurns.add(titleTurn);
        }
        titleTurns.addAll(turns);
        resolvedTopic = titles.generateTitle(OwnerPrompts.OWNER_CHAT_TITLE, List.of(), titleTurns);
        TextValidation.modelText(resolvedTopic, 20, "자동 확정 주제");
        if (resolvedTopic.codePointCount(0, resolvedTopic.length()) < 5)
          throw ApiException.badGateway("자동 확정 주제는 5~20자로 작성해야 합니다.");
        topicSource = "auto";
      }
      timing.mark("infer_topic_if_required");
      List<float[]> preparedVectors;
      try {
        List<String> texts = new ArrayList<>();
        // content 컬럼과 같은 문장(추천 질문·사용자 발언·AI 답변)을 임베딩한다.
        for (Object turn : turns) {
          texts.add(MessageWriter.formatConversationContent(JsonUtils.text(JsonUtils.path(turn, "openingQuestion")),
              JsonUtils.text(JsonUtils.path(turn, "user")), JsonUtils.text(JsonUtils.path(turn, "assistant"))));
        }
        preparedVectors = ai.embed(texts);
      } catch (ApiException failure) {
        log.warn("owner_embedding_deferred ownerEmail={} pairCount={} reason={}",
            user, turns.size(), failure.getMessage());
        preparedVectors = new ArrayList<>(Collections.nCopies(turns.size(), null));
      }
      final List<float[]> turnVectors = preparedVectors;
      if (turnVectors.size() != turns.size())
        throw ApiException.badGateway("대화 임베딩 개수가 다릅니다.");
      final String storedTopic = resolvedTopic;
      final String storedTopicSource = topicSource;
      // 제목·임베딩을 준비하는 동안 취소됐으면 저장을 시작하지 않는다.
      if (cancelled.getAsBoolean())
        throw new CancellationException();
      Long batch = existing == null ? memberDataService.getNextSequenceValue("sessions", "session_id") : existing;
      tx.executeWithoutResult(
          s -> {
            memberDataService.lockMember(user);
            int n = 0;
            if (existing == null) {
              sessionsDao.insertOwnerSession(ownerSession(user, batch, storedTopic));
            } else {
              sessionsDao.selectSessionForUpdate(batch);
              Map<String, Object> now = memberDataService.requireOwnerSession(user, batch);
              List<Map<String, Object>> existingTurns = sessionMessagesDao.selectAllSessionMessages(batch);
              if (!Objects.equals(now.get("turn_count"), target.get("turn_count"))
                  || !Objects.equals(now.get("topic"), target.get("topic"))
                  || !Objects.equals(now.get("status"), target.get("status"))
                  || !Objects.equals(now.get("analysis"), target.get("analysis"))) {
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
              sessionsDao.updateSessionAnalysis(batch, JsonUtils.write(json, checkpoint));
              sessionMessagesDao.updateMessagesPending(batch);
              n = ((Number) now.get("turn_count")).intValue();
              if (!storedTopic.equals(JsonUtils.text(now.getOrDefault("stored_topic", now.get("topic"))))) {
                if (sessionsDao.updateOwnerSessionAutoTopic(ownerSession(user, batch, storedTopic)) != 1)
                  throw ApiException.conflict("대화 제목이 변경되었습니다. 다시 시도해 주세요.");
              }
            }
            int vectorIndex = 0;
            for (Object turn : turns) {
              Long id = memberDataService.getNextSequenceValue("session_messages", "id");
              Map<String, Object> savedResponse = new LinkedHashMap<>();
              savedResponse.put("requestedMemory", JsonUtils.text(JsonUtils.path(turn, "requestedMemory")));
              String openingQuestion = JsonUtils.text(JsonUtils.path(turn, "openingQuestion"));
              if (!openingQuestion.isBlank())
                savedResponse.put("openingQuestion", openingQuestion);
              messages.insertConversationPair(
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
                  false,
                  savedResponse,
                  JsonUtils.map(JsonUtils.path(turn, "classification")));
              String remembered = JsonUtils.text(JsonUtils.path(turn, "requestedMemory"));
              if (!remembered.isBlank())
                memberDataService.updateRequestedMemory(user, id, remembered,
                    JsonUtils.text(JsonUtils.path(turn, "classification", "level")));
            }
            Map<String, Object> counted = JsonUtils.parseMap(json,
                memberDataService.requireOwnerSession(user, batch).get("analysis"));
            counted.put("turnCount", n);
            if (!storedTopicSource.isBlank())
              counted.put("topicSource", storedTopicSource);
            sessionsDao.updateSessionAnalysis(batch, JsonUtils.write(json, counted));
            // 저장 도중 취소됐으면 커밋하지 않고 롤백한다. 스레드를 interrupt하지 않으므로 DB 연결은 정상으로 남는다.
            if (cancelled.getAsBoolean())
              throw new CancellationException();
          });
      timing.mark("db_transaction");
      timing.success();
      return batch;
    }
  }

  // 소유자의 대화 세션 목록을 조회한다.
  public List<QueryResponse.Session> getConversations(String user) {
    memberDataService.requireMember(user);
    List<QueryResponse.Session> sessions = new ArrayList<>();
    for (Map<String, Object> row : sessionsDao.selectAllOwnerSessions(user)) {
      sessions.add(QueryResponse.Session.from(row));
    }
    return sessions;
  }

  // 세션의 원문과 분석 초안을 조회한다.
  public Map<String, Object> getConversation(String user, Long batch) {
    Map<String, Object> row = memberDataService.requireOwnerSession(user, batch);
    Map<String, Object> r = new LinkedHashMap<>(row);
    r.put("analysis", JsonUtils.parse(json, row.get("analysis")));
    List<Map<String, Object>> turns = sessionMessagesDao.selectAllSessionMessages(batch);
    r.put("turns", turns);
    // 첫 발언 전에 AI가 던진 추천 질문은 대화방을 다시 열 때 첫 AI 말풍선으로 보여 준다.
    if (!turns.isEmpty()) {
      String openingQuestion = openingQuestion(turns.getFirst());
      if (!openingQuestion.isBlank())
        r.put("openingQuestion", openingQuestion);
    }
    return r;
  }

  // 첫 발언(추천 질문으로 시작했으면 그 질문)의 앞 30자로 임시 제목을 만든다. 짧은 답보다 질문이 대화를 잘 나타낸다.
  private static String provisionalTopic(String firstUserText, String openingQuestion) {
    String titleSource = openingQuestion == null || openingQuestion.isBlank() ? firstUserText : openingQuestion;
    String compact = titleSource.strip().replaceAll("\\s+", " ");
    return compact.substring(0, compact.offsetByCodePoints(0,
        Math.min(30, compact.codePointCount(0, compact.length()))));
  }

  // 새 대화의 첫 발언을 받으면 답변 생성 전에 빈 대화방을 만든다. 화면이 대화방 ID로 작성 중인 답변을 추적할 수 있게 한다.
  // 임시 제목 표시(topicSource=provisional)를 남겨 첫 답변 저장과 3쌍 이후 자동 제목 확정이 새 대화와 같게 동작한다.
  private Long createOwnerSession(String email, String topic) {
    memberDataService.requireMember(email);
    Long sessionId = memberDataService.getNextSequenceValue("sessions", "session_id");
    Map<String, Object> analysis = new LinkedHashMap<>();
    analysis.put("topicSource", "provisional");
    tx.executeWithoutResult(s -> {
      sessionsDao.insertOwnerSession(ownerSession(email, sessionId, topic));
      sessionsDao.updateSessionAnalysis(sessionId, JsonUtils.write(json, analysis));
    });
    return sessionId;
  }

  // 미리 만든 대화방에 첫 답변이 저장되지 않았으면(취소·실패) 대화방을 비활성화한다. 저장된 원문이 있으면 그대로 둔다.
  private void discardEmptyOwnerSession(String email, Long sessionId) {
    if (sessionId == null)
      return;
    try {
      tx.executeWithoutResult(s -> {
        if (sessionsDao.deleteEmptyOwnerSession(ownerSession(email, sessionId, null)) == 1)
          contextService.deactivateSession(sessionId);
      });
    } catch (RuntimeException failure) {
      log.warn("owner_empty_session_discard_failed ownerEmail={} sessionId={}", email, sessionId, failure);
    }
  }

  // DAO에 넘길 소유자 대화방 엔티티를 만든다. 주제가 필요 없는 삭제에는 topic에 null을 넘긴다.
  private static Sessions ownerSession(String ownerEmail, Long sessionId, String topic) {
    Sessions session = new Sessions();
    session.setSessionId(sessionId);
    session.setOwnerEmail(ownerEmail);
    session.setTopic(topic);
    return session;
  }

  // 저장된 메시지 행의 metadata에서 첫 발언 전 추천 질문을 읽는다. 없으면 빈 문자열이다.
  private String openingQuestion(Map<String, Object> message) {
    Map<String, Object> metadata = JsonUtils.parseMap(json, message.get("metadata"));
    return JsonUtils.text(JsonUtils.path(metadata, "response", "openingQuestion"));
  }

  // 추천 질문을 준비하고 저장 성공 후 문맥 동기화를 비동기로 이어 간다.
  private Map<String, Object> generateReplyAndScheduleFollowUp(String email, Long sessionId, String content,
      String selectedQuestion, Consumer<String> onDelta, BooleanSupplier cancelled) {
    List<String> questions = assessmentService.getSuggestedQuestions(email);
    // 길이는 MessageRequest(@Size(max = 500))에서 검증하므로 공백 질문만 없는 것으로 처리한다.
    String question = null;
    if (selectedQuestion != null && !selectedQuestion.isBlank())
      question = selectedQuestion.strip();
    if (question != null && !questions.contains(question)) {
      questions = new ArrayList<>(questions);
      questions.add(question);
    }
    Map<String, Object> response = generateAndSaveReply(email, sessionId,
        content, questions, question, onDelta, cancelled);
    Long id = ((Number) response.get("id")).longValue();
    Runnable followUp = () -> {
      try {
        contextService.synchronizeConversationContext(id);
      } catch (RuntimeException failure) {
        log.error("owner_context_sync_failed ownerEmail={} sessionId={}", email, id, failure);
      }
    };
    // 답변 완료를 문맥 동기화가 끝날 때까지 지연시키지 않는다.
    Thread.ofVirtual().name("owner-follow-up-" + id).start(followUp);
    return response;
  }

  // 새 발언의 답변을 스트리밍한다. 새 대화는 sessionId가 null인 message로 요청한다.
  public ActiveConversationStream startReplyStream(String email, UUID requestId, SessionMessages message,
      String selectedQuestion, boolean voice, OwnerStreamEvents events) {
    return startStream(email, requestId,
        cancelled -> run(email, requestId, message, selectedQuestion, voice, events, cancelled));
  }

  // 분석 전 발언의 답변을 다시 스트리밍한다. regenerate면 저장된 발언으로, 아니면 message의 userText로 정정해 답한다.
  public ActiveConversationStream startRewriteStream(String email, UUID requestId, SessionMessages message,
      boolean regenerate, OwnerStreamEvents events) {
    return startStream(email, requestId,
        cancelled -> runRewrite(email, requestId, message, regenerate, events, cancelled));
  }

  // 요청을 등록한 뒤 실행해 중복 생성과 다른 사용자의 취소를 막는다. 실행이 끝나면 요청 등록을 해제한다.
  private ActiveConversationStream startStream(String email, UUID requestId, Consumer<AtomicBoolean> task) {
    AtomicBoolean cancelled = new AtomicBoolean();
    Thread worker = Thread.ofVirtual().name("owner-answer-" + requestId).unstarted(() -> {
      try {
        task.accept(cancelled);
      } finally {
        activeStreams.remove(requestId);
      }
    });
    ActiveConversationStream active = new ActiveConversationStream(email, cancelled, worker);
    if (activeStreams.putIfAbsent(requestId, active) != null)
      throw ApiException.conflict("이미 진행 중인 요청입니다.");
    worker.start();
    return active;
  }

  // 본인이 시작한 스트리밍 요청만 취소한다. 없거나 다른 사용자의 요청이면 false다.
  public boolean cancelReplyGeneration(String email, UUID requestId) {
    ActiveConversationStream active = activeStreams.get(requestId);
    if (active == null || !active.getEmail().equals(email))
      return false;
    active.cancel("explicit_cancel");
    return true;
  }

  // 가상 스레드에서 답변을 스트리밍하면서 첫 음성 구간을 미리 준비하고, 저장 후 음성·완료 이벤트를 보낸다.
  // 새 대화면 답변 생성 전에 대화방을 만들어 session 이벤트로 알리고, 첫 답변이 저장되지 않으면(취소·실패) 그 대화방을 지운다.
  // 취소되면 오류 대신 완료로 끝낸다.
  private void run(String email, UUID requestId, SessionMessages message, String selectedQuestion, boolean voice,
      OwnerStreamEvents events, AtomicBoolean cancelled) {
    Long createdSessionId = null;
    boolean saved = false;
    try (StreamingAnswerAudio prepared = new StreamingAnswerAudio(
        text -> audioService.prepareFirstSegmentAudio(email, requestId, text))) {
      events.ready(requestId);
      if (cancelled.get()) {
        events.complete();
        return;
      }
      Long sessionId = message.getSessionId();
      if (sessionId == null) {
        String topic = provisionalTopic(message.getUserText(), selectedQuestion);
        createdSessionId = createOwnerSession(email, topic);
        sessionId = createdSessionId;
        events.session(sessionId, topic);
      }
      Consumer<String> onDelta = delta -> {
        events.delta(delta);
        if (!cancelled.get())
          prepared.append(delta);
      };
      Map<String, Object> result = generateReplyAndScheduleFollowUp(email, sessionId, message.getUserText(),
          selectedQuestion, onDelta, cancelled::get);
      saved = true;
      if (cancelled.get()) {
        events.complete();
        return;
      }
      List<String> segments = audioService.splitAnswerIntoAudioSegments(lastAnswer(result));
      if (voice)
        deliverAudio(prepared, segments, requestId, events, cancelled);
      else if (!segments.isEmpty())
        prepared.retain(segments.getFirst());
      if (cancelled.get()) {
        events.complete();
        return;
      }
      events.done(result);
      events.complete();
    } catch (Exception failure) {
      if (cancelled.get()) {
        events.complete();
      } else {
        log.error("owner_reply_stream_failed ownerEmail={} requestId={} sessionId={}",
            email, requestId, createdSessionId != null ? createdSessionId : message.getSessionId(), failure);
        events.failed("응답을 생성하지 못했습니다. 다시 시도해 주세요.");
      }
    } finally {
      // 취소·실패로 첫 답변이 저장되지 않았으면 미리 만든 빈 대화방을 남기지 않는다.
      if (!saved)
        discardEmptyOwnerSession(email, createdSessionId);
    }
  }

  // 가상 스레드에서 정정·재생성 답변을 스트리밍하고 저장 후 갱신된 대화를 보낸다.
  // 취소되면 오류 대신 완료로 끝낸다. 발언 상태 확인 같은 요청 오류(429 제외 4xx)는 원인 문구를 그대로 전달한다.
  private void runRewrite(String email, UUID requestId, SessionMessages message, boolean regenerate,
      OwnerStreamEvents events, AtomicBoolean cancelled) {
    try {
      events.ready(requestId);
      String content = regenerate ? null : message.getUserText();
      Map<String, Object> result = rewriteMessage(email, message.getSessionId(), message.getId(), content,
          regenerate, events::delta, cancelled::get);
      if (cancelled.get()) {
        events.complete();
        return;
      }
      events.done(result);
      events.complete();
    } catch (Exception failure) {
      if (cancelled.get())
        events.complete();
      else if (failure instanceof ApiException requestFailure && requestFailure.status() < 500
          && requestFailure.status() != 429)
        events.failed(requestFailure.getMessage());
      else
        events.failed("답변을 다시 작성하지 못했습니다. 다시 시도해 주세요.");
    }
  }

  // 저장된 대화의 마지막 AI 답변을 꺼낸다.
  private String lastAnswer(Map<String, Object> result) {
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> turns = (List<Map<String, Object>>) result.get("turns");
    return (String) turns.getLast().get("assistant_text");
  }

  // 저장된 최종 답변과 일치하는 준비 음성만 반환하며 음성 실패는 텍스트 저장 성공과 분리한다.
  private void deliverAudio(StreamingAnswerAudio prepared, List<String> segments, UUID requestId,
      OwnerStreamEvents events, AtomicBoolean cancelled) throws InterruptedException {
    long waitingAt = System.nanoTime();
    byte[] wav;
    try {
      wav = prepared.finish(segments.getFirst(), cancelled::get);
    } catch (ExecutionException | IllegalStateException failure) {
      if (!cancelled.get())
        events.audioError("답변 음성을 준비하지 못했습니다. 대화 화면에서 다시 재생해 주세요.");
      return;
    }
    if (wav == null || cancelled.get())
      return;
    events.audio(wav, segments.size());
    log.info("owner_audio_prepared requestId={} preparationMs={} waitAfterSaveMs={}",
        requestId, prepared.elapsedMs(), (System.nanoTime() - waitingAt) / 1_000_000);
  }

  // 과거 발언 검색과 답변 생성을 수행하며 답변 텍스트를 onDelta로 스트리밍한다.
  // 현재 문맥으로 먼저 답하며 검색이 필요할 때만 검색어를 생성하고 세션→장기기억 순서를 적용한다.
  // 지식 검색을 쓸 수 없으면 같은 도구 계약에서 최신 원문 벡터 검색으로 대체한다.
  // excludeCurrentSession이면 정정·재생성처럼 현재 대화방 결과를 검색 근거에서 뺀다.
  private Result ownerReply(String owner, Long currentSession, Map<String, Object> request, String instructions,
      Consumer<String> onDelta, BooleanSupplier cancelled, boolean excludeCurrentSession) {
    long replyStarted = System.nanoTime();
    Log.conversationContext("owner", currentSession, request);
    log.info("owner_answer req={} sessionId={} worker={} excludeCurrentSession={}",
        Log.requestNumber(), currentSession, Thread.currentThread().getName(), excludeCurrentSession);
    KnowledgeToolSession session = cloneTools.createKnowledgeToolSession(owner, owner, currentSession, 4, false,
        () -> SearchPlan.prepare(ai, schemas, JsonUtils.text(request.get("content")), request, cancelled));
    if (excludeCurrentSession) session.excludeSession(currentSession);
    instructions += "\n" + KnowledgePrompts.FIXED_SEARCH;
    try (Log.Timing timing = Log.timing("owner.knowledge_answer")) {
      long start = replyStarted, inputTokens = 0, outputTokens = 0, cachedTokens = 0;
      KnowledgeResults evidence = new KnowledgeResults();
      List<Object> input = new ArrayList<>();
      input.add(Map.of("role", "user", "content", JsonUtils.write(json, request)));
      String prompt = instructions + "\n" + KnowledgePrompts.OWNER_UNIFIED;
      for (int step = 0; step <= KnowledgeToolSession.TOOL_CALL_LIMIT; step++) {
        if (cancelled.getAsBoolean())
          throw new CancellationException();
        Map<String, ToolCallback> callbacks = step < KnowledgeToolSession.TOOL_CALL_LIMIT ? session.tools() : Map.of();
        List<Map<String, Object>> descriptors = new ArrayList<>();
        for (ToolCallback callback : callbacks.values())
          descriptors.add(cloneTools.descriptor(callback));
        AssistantTextStream stream = new AssistantTextStream(json, delta -> {
          if (cancelled.getAsBoolean())
            throw new CancellationException();
          Log.firstText();
          onDelta.accept(delta);
        });
        List<Object> compact = KnowledgeResults.compactModelInput(json, input);
        Map<String, Object> response = ai.streamRespond(prompt, compact, schemas.ownerKnowledgeReply(), descriptors,
            stream::accept, cancelled);
        if (cancelled.getAsBoolean())
          throw new CancellationException();
        if (!"completed".equals(response.get("status")))
          throw ApiException.badGateway("검색·답변 응답이 완료되지 않았습니다.");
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
              OpenAiClient.parseStructuredOutput(json, response));
          validateOwnerAnswer(answer);
          List<Object> selected = JsonUtils.list(answer.remove("selectedMessageIds"));
          evidence.validateAnswerEvidence(selected);
          evidence.log(selected.size());
          session.logSummary();
          log.info("owner_evidence req={} sessionId={} selectedMessageIds={}",
              Log.requestNumber(), currentSession, selected);
          timing.success();
          SearchPlan searchPlan = session.existingPlan();
          if (searchPlan != null) {
            inputTokens += searchPlan.inputTokens();
            outputTokens += searchPlan.outputTokens();
            cachedTokens += searchPlan.cachedTokens();
          }
          return new Result(answer, JsonUtils.text(ai.models().get("answer")), inputTokens, outputTokens,
              (System.nanoTime() - start) / 1_000_000, cachedTokens, searchPlan == null ? 0 : searchPlan.retries());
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
            throw ApiException.badGateway("허용되지 않은 검색 도구입니다.");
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
      throw ApiException.badGateway("답변 생성 단계를 완료하지 못했습니다.");
    }
  }

  // 공급자가 구조화 출력을 위반해도 저장 전 기존 필드와 근거 배열을 검증한다.
  private void validateOwnerAnswer(Map<String, Object> answer) {
    if (!(answer.get("assistant") instanceof String) || !(answer.get("requestedMemory") instanceof String)
        || !(answer.get("selectedMessageIds") instanceof List<?>))
      throw ApiException.badGateway("owner 응답 형식이 올바르지 않습니다.");
    Map<String, Object> classification = JsonUtils.map(answer.get("userMessageClassification"));
    if (!List.of("L1", "L2", "L3", "L4").contains(JsonUtils.text(classification.get("level")))
        || !(classification.get("reason") instanceof String))
      throw ApiException.badGateway("메시지 분류가 올바르지 않습니다.");
    if (answer.size() != 4)
      throw ApiException.badGateway("owner 응답에 허용되지 않은 필드가 있습니다.");
  }

}
