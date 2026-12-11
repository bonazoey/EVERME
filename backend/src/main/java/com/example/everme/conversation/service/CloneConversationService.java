package com.example.everme.conversation.service;

import com.example.everme.access.service.ConversationAccessService;
import com.example.everme.member.service.MemberDataService;

import com.example.everme.conversation.support.MessageWriter;
import com.example.everme.conversation.support.ConversationTitles;
import com.example.everme.clone.support.Catalog;
import com.example.everme.common.TextValidation;
import com.example.everme.conversation.support.AnswerEvidence;
import com.example.everme.conversation.support.KnowledgeToolSession;
import com.example.everme.conversation.support.AnswerClaims;
import com.example.everme.conversation.support.ClaimTextStream;
import com.example.everme.conversation.support.KnowledgeResults;
import com.example.everme.conversation.support.SearchPlan;
import com.example.everme.conversation.prompt.KnowledgePrompts;
import com.example.everme.conversation.support.ViewerAnswerControl;

import com.example.everme.ai.Ai;
import com.example.everme.conversation.support.CloneTools;
import com.example.everme.ai.AiSchemas;
import com.example.everme.ai.OpenAiClient;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.Log;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.EvidenceDao;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.conversation.prompt.ViewerPrompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 정보이용자 대화와 대변인 답변·근거 확인을 조율한다.
@Service
public class CloneConversationService {
  private final SessionsDao sessionDao;
  private final SessionMessagesDao messageDao;
  private final MemberDataService records;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final ContextService contexts;
  private final MessageWriter messages;
  private final Ai ai;
  private final ConversationTitles titles;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final ConversationKnowledgeService memory;
  private final CloneTools cloneTools;
  private final EvidenceDao evidenceDao;

  public CloneConversationService(SessionsDao sessionDao, SessionMessagesDao messageDao, MemberDataService records, ObjectMapper json, TransactionTemplate tx, ContextService contexts, MessageWriter messages, Ai ai, ConversationTitles titles, Catalog catalog, AiSchemas schemas, ConversationKnowledgeService memory, CloneTools cloneTools, EvidenceDao evidenceDao) {
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.records = records;
    this.json = json;
    this.tx = tx;
    this.contexts = contexts;
    this.messages = messages;
    this.ai = ai;
    this.titles = titles;
    this.catalog = catalog;
    this.schemas = schemas;
    this.memory = memory;
    this.cloneTools = cloneTools;
    this.evidenceDao = evidenceDao;
  }

  private static final Logger log = LoggerFactory.getLogger(CloneConversationService.class);
  // 대화 제목을 만드는 데 쓰는 첫 대화 쌍 수(소유자 대화와 같음)
  private static final int TITLE_TURNS = 3;

  // 본인 대변인 대화 제목을 변경한다. 클론 권한 철회 후에도 본인 기록은 관리할 수 있다.
  public void rename(String owner, String viewer, Sessions session) {
    String title = session.getTopic() == null ? "" : session.getTopic().trim();
    if (title.isEmpty() || title.length() > 1000) throw ApiException.badRequest("대화 제목을 확인해 주세요.");
    if (sessionDao.updateViewerSessionTopic(owner, viewer, session.getSessionId(), title) != 1)
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
  }

  // 본인 대화와 문맥을 같은 트랜잭션에서 논리 비활성화한다.
  public void deactivate(String owner, String viewer, Long sessionId) {
    tx.executeWithoutResult(status -> {
      lockViewerSession(owner, viewer, sessionId);
      if (sessionDao.deleteViewerSession(owner, viewer, sessionId) != 1)
        throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      contexts.deactivateSession(sessionId);
    });
  }

  // 삭제는 소유자 분석 상태에 의존하지 않는다. 버전을 올려 생성 중인 답변의 저장도 차단한다.
  public boolean deactivateMessage(String owner, String viewer, Long sessionId, Long messageId) {
    return Boolean.TRUE.equals(tx.execute(status -> {
      Map<String, Object> session = lockViewerSession(owner, viewer, sessionId);
      if (messageDao.deleteViewerMessage(owner, viewer, sessionId, messageId) != 1)
        throw new ApiException(404, "메시지를 찾을 수 없습니다.");
      Map<String, Object> details = JsonUtils.parseMap(json, session.get("analysis"));
      details.put("version", JsonUtils.longValue(details.get("version")) + 1);
      sessionDao.updateSessionAnalysis(sessionId, JsonUtils.write(json, details));
      contexts.deactivateMessage(messageId);
      contexts.invalidateSummaries(sessionId);
      boolean deleted = sessionDao.deleteEmptyViewerSession(owner, viewer, sessionId) == 1;
      if (deleted) contexts.deactivateSession(sessionId);
      return deleted;
    }));
  }

  // 참여자 범위만 확인한다. 이미 만들어진 본인 대화 요약은 현재 클론 등급으로 다시 가리지 않는다.
  public Map<String, Object> prepareConversationContext(String owner, String viewer, Long sessionId) {
    if (sessionDao.selectViewerSession(sessionId, owner, viewer) == null)
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    Map<String, Object> result = new LinkedHashMap<>(contexts.prepareConversationContext(sessionId));
    result.put("sessionId", sessionId.toString());
    return result;
  }

  // 저장된 답변 본문을 조회하며 음성·근거와 동일한 공개 등급 검사를 적용한다.
  public String getAssistantText(String owner, String viewer, Long sessionId, Long messageId, int maxAccessLevel) {
    Map<String, Object> response = getStoredAnswer(owner, viewer, sessionId, messageId);
    if (!answerVisible(response, maxAccessLevel))
      throw new ApiException(403, "현재 접근 범위로는 볼 수 없는 답변이에요.");
    String answer = JsonUtils.text(response.get("answer"));
    if (answer.isBlank()) throw ApiException.conflict("아직 생성된 AI 답변이 없습니다.");
    return answer;
  }

  // 답변 저장·삭제는 모두 소유자 행 다음 세션 행 순서로 잠근다.
  private Map<String, Object> lockViewerSession(String owner, String viewer, Long sessionId) {
    records.lockMember(owner);
    Map<String, Object> session = sessionDao.selectSessionForUpdate(sessionId);
    if (session == null || !owner.equals(session.get("owner_email"))
        || !viewer.equals(session.get("viewer_email")) || !"viewer".equals(session.get("conversation_type")))
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    return session;
  }

  // 현재 문맥과 검색 도구를 이용해 정보이용자 접근 등급 안에서 대변인 답변을 생성하고 원문을 보존한다.
  public Map<String, Object> generateAndSaveAnswer(String ownerEmail, String viewerEmail, SessionMessages message, int maxAccessLevel) {
    return generateAndSaveAnswer(ownerEmail, viewerEmail, message, maxAccessLevel, ViewerAnswerControl.none());
  }

  // 스트림 질문: control로 진행 단계를 알리고, 저장 전에 중지되면 CancellationException을 던진다(아무것도 저장하지 않음).
  public Map<String, Object> generateAndSaveAnswer(String ownerEmail, String viewerEmail, SessionMessages message, int maxAccessLevel, ViewerAnswerControl control) {
    return generateAndSaveAnswer(ownerEmail, viewerEmail == null ? ownerEmail : viewerEmail, message.getSessionId(), message.getUserText(), maxAccessLevel, control);
  }

  // 요청 범위와 현재 상태를 확인하고 작업 또는 대화 세션을 시작한다.
  public Map<String, Object> createConversation(String owner, String actor, Long batch) {
    records.requireMember(owner);
    records.requireMember(actor);
    if (batch != null) records.requireOwnerSession(owner, batch);
    Long session = records.getNextSequenceValue("sessions", "session_id");
    Map<String, Object> details = JsonUtils.object();
    details.put("version", 0);
    if (batch != null) details.put("batchId", batch.toString());
    tx.executeWithoutResult(
        status -> {
          records.lockMember(owner);
          sessionDao.insertViewerSession(session, owner, actor, JsonUtils.write(json, details));
        });
    return getCurrentConversationHistory(owner, actor);
  }

  // 선택한 소유자·정보이용자의 현재(최신) 대화 이력을 조회한다. 방금 만든 빈 대화처럼 등급 판단이 필요 없는 경우에 쓴다.
  public Map<String, Object> getCurrentConversationHistory(String owner, String actor) {
    return getCurrentConversationHistory(owner, actor, ConversationAccessService.OWNER_LEVEL);
  }

  // 선택한 소유자·정보이용자의 현재(최신) 대화 이력을 지금 접근 등급 기준으로 조회한다.
  public Map<String, Object> getCurrentConversationHistory(String owner, String actor, int maxAccessLevel) {
    records.requireMember(owner);
    records.requireMember(actor);
    return buildConversationHistory(owner, actor, sessionDao.selectCurrentViewerSession(owner, actor), maxAccessLevel);
  }

  // 지정한 대변인 대화의 이력을 지금 접근 등급 기준으로 조회한다. 본인의 대화가 아니면 빈 결과다.
  public Map<String, Object> getConversationHistory(String owner, String actor, Long sessionId, int maxAccessLevel) {
    records.requireMember(owner);
    records.requireMember(actor);
    return buildConversationHistory(owner, actor, sessionDao.selectViewerSession(sessionId, owner, actor), maxAccessLevel);
  }

  // 대화 이력을 조립한다. 답변 당시 등급이 지금 등급보다 높았던 답변은 내용을 가리고(hidden),
  // 그런 답변이 있는 대화는 이어서 질문할 수 없게(continuable=false) 한다. 이어서 물으면 가린 답변이 대화 문맥으로 다시 쓰이기 때문이다.
  private Map<String, Object> buildConversationHistory(String owner, String actor, Map<String, Object> selected, int maxAccessLevel) {
    Map<String, Object> result = JsonUtils.object();
    if (selected == null) return result;
    Long session = (Long) selected.get("session_id");
    Map<String, Object> details = JsonUtils.parseMap(json, selected.get("analysis"));
    result.put("sessionId", session.toString());
    result.put("viewerEmail", actor.toString());
    result.put("version", JsonUtils.longValue(details.get("version")));
    result.put("batchId", details.get("batchId"));
    boolean continuable = true;
    List<Object> messages = JsonUtils.childList(result, "messages");
    for (Map<String, Object> turn : messageDao.selectAllViewerMessages(owner, actor, session)) {
      Map<String, Object> metadata = JsonUtils.parseMap(json, turn.get("metadata"));
      Map<String, Object> message = JsonUtils.object();
      message.put("messageId", String.valueOf(turn.get("id")));
      message.put("question", JsonUtils.text(metadata.get("user_text")));
      Object response = metadata.get("response");
      if (answerVisible(response, maxAccessLevel)) {
        message.put("response", withoutSourceContent(response));
      } else {
        continuable = false;
        Map<String, Object> hidden = JsonUtils.object();
        hidden.put("hidden", true);
        message.put("response", hidden);
      }
      messages.add(message);
    }
    result.put("continuable", continuable);
    return result;
  }

  // 저장된 답변이 지금 등급으로 볼 수 있는지 확인한다. 답변 당시 등급(accessLevel)이 없으면 L4만 볼 수 있다.
  private static boolean answerVisible(Object response, int maxAccessLevel) {
    if (maxAccessLevel >= ConversationAccessService.OWNER_LEVEL) return true;
    Object level = JsonUtils.path(response, "accessLevel");
    return level instanceof Number number && number.intValue() <= maxAccessLevel;
  }

  // 정보이용자의 대변인 대화 목록을 마지막 질문 순으로 조회한다. 권한이 철회된 클론과의 대화와 빈 대화는 뺀다.
  // 저장한 제목이 없으면 첫 질문 앞부분을 쓴다.
  public Map<String, Object> getConversations(String viewer) {
    records.requireMember(viewer);
    List<Object> items = JsonUtils.array();
    for (Map<String, Object> row : sessionDao.selectAllViewerSessions(viewer)) {
      Map<String, Object> item = JsonUtils.object();
      String question = JsonUtils.text(row.get("first_question")).strip();
      item.put("id", String.valueOf(row.get("session_id")));
      item.put("ownerEmail", row.get("owner_email"));
      item.put("ownerName", row.get("owner_name"));
      // 첫 3쌍으로 만든 제목이 있으면 쓰고, 아직 없으면 첫 질문 앞부분을 임시 제목으로 쓴다.
      String topic = JsonUtils.text(row.get("topic")).strip();
      item.put("title", !topic.isEmpty() ? topic : question.length() > 30 ? question.substring(0, 30) : question);
      item.put("messageCount", ((Number) row.get("message_count")).intValue());
      item.put("lastMessageAt", row.get("last_message_at"));
      items.add(item);
    }
    Map<String, Object> result = JsonUtils.object();
    result.put("items", items);
    return result;
  }

  // 다시 여는 대화에는 저장 당시의 출처 원문·도구 결과를 싣지 않는다. 원문은 evidence()가 현재 등급으로 다시 확인해 준다.
  private Object withoutSourceContent(Object stored) {
    if (!JsonUtils.isMap(stored)) return stored;
    Map<String, Object> response = JsonUtils.copy(JsonUtils.map(stored));
    response.remove("trace");
    List<Object> sources = JsonUtils.array();
    for (Object value : JsonUtils.list(JsonUtils.path(response, "provenance", "sources"))) {
      Map<String, Object> source = JsonUtils.object();
      source.put("id", JsonUtils.path(value, "id"));
      source.put("type", JsonUtils.path(value, "type"));
      Object similarity = JsonUtils.path(value, "similarity");
      if (similarity != null) source.put("similarity", similarity);
      sources.add(source);
    }
    if (JsonUtils.isMap(response.get("provenance"))) JsonUtils.map(response.get("provenance")).put("sources", sources);
    return response;
  }

  // FR-069: 저장된 답변의 출처를 현재 접근 등급으로 다시 확인한다. 소유자 기록은 원문 전체 문장·날짜와 함께 돌려주고,
  // 등급 밖이거나 확인할 수 없는 기록은 내용 없이 hidden=true로 가린다. 정보이용자 본인 대화 출처는 저장된 내용을 그대로 쓴다.
  public Map<String, Object> evidence(String owner, String viewer, Long sessionId, Long messageId, int maxAccessLevel) {
    Map<String, Object> response = getStoredAnswer(owner, viewer, sessionId, messageId);
    // 대화 이력에서 가린 답변(답변 당시 등급이 지금보다 높음)은 근거도 보여주지 않는다.
    if (!answerVisible(response, maxAccessLevel)) {
      throw new ApiException(403, "현재 접근 범위로는 볼 수 없는 답변이에요.");
    }
    List<Object> sources = JsonUtils.array();
    for (Object stored : JsonUtils.list(JsonUtils.path(response, "provenance", "sources"))) {
      sources.add(sourceRecord(owner, JsonUtils.map(stored), maxAccessLevel));
    }
    Map<String, Object> result = JsonUtils.object();
    result.put("messageId", messageId.toString());
    result.put("accessLevel", maxAccessLevel);
    result.put("sources", sources);
    return result;
  }

  // FR-059: 저장된 답변을 음성으로 읽을 문장을 만든다. 지금 등급으로 가린 답변은 읽지 않는다.
  // 문장 규칙(추론 앞 "제 추측으로는"·"내 생각엔", 불확실 안내)은 AnswerClaims.speech가 정한다.
  public String getAnswerSpeechText(String owner, String viewer, Long sessionId, Long messageId, int maxAccessLevel) {
    Map<String, Object> response = getStoredAnswer(owner, viewer, sessionId, messageId);
    if (!answerVisible(response, maxAccessLevel)) {
      throw new ApiException(403, "현재 접근 범위로는 들을 수 없는 답변이에요.");
    }
    String speech = AnswerClaims.speech(response);
    if (speech.isBlank()) throw new ApiException(404, "읽을 답변이 없어요.");
    return speech;
  }

  // 이용자 본인 대화방에 저장된 답변 한 건을 찾는다. 다른 대화방의 답변 ID면 404다.
  private Map<String, Object> getStoredAnswer(String owner, String viewer, Long sessionId, Long messageId) {
    for (Map<String, Object> row : messageDao.selectAllViewerMessages(owner, viewer, sessionId)) {
      if (row.get("id") instanceof Number id && id.longValue() == messageId) {
        return JsonUtils.map(JsonUtils.parseMap(json, row.get("metadata")).get("response"));
      }
    }
    throw new ApiException(404, "답변을 찾을 수 없습니다.");
  }

  // 출처 한 건을 경로별로 다시 확인해 화면에 보낼 형태로 만든다.
  private Map<String, Object> sourceRecord(String owner, Map<String, Object> stored, int maxAccessLevel) {
    String id = JsonUtils.text(stored.get("id"));
    String type = JsonUtils.text(stored.get("type"));
    Map<String, Object> source = JsonUtils.object();
    source.put("id", id);
    source.put("type", type);
    if (stored.get("similarity") != null) source.put("similarity", stored.get("similarity"));
    switch (type) {
      case "SESSION_RAG", "MEMORY" -> {
        Map<String, Object> record = ownerRecord(owner, type, id);
        if (record == null || !levelVisible(record.get("access_level"), maxAccessLevel)) {
          source.put("hidden", true);
          return source;
        }
        source.put("content", JsonUtils.text(record.get("user_text")));
        source.put("recordedAt", record.get("recorded_at"));
        source.put("sessionId", record.get("session_id") == null ? null : String.valueOf(record.get("session_id")));
        return source;
      }
      case "PROFILE" -> {
        if (!CloneTools.isProfileElementVisible(id, maxAccessLevel)) {
          source.put("hidden", true);
          return source;
        }
        // 분석 점수가 근거로 삼은 소유자 원문을 함께 보여 준다(분석 이유는 저장된 value.reason에 있다).
        source.putAll(profileBasis(owner, JsonUtils.path(stored, "value", "sourceIds"), maxAccessLevel));
      }
      default -> {
        // CHAT_CONTEXT·SUMMARY·VIEWER_RAG는 정보이용자 본인의 대화라 저장 내용을 그대로 보여준다.
      }
    }
    Map<String, Object> copy = JsonUtils.copy(stored);
    copy.putAll(source);
    return copy;
  }

    private static final String DEFAULT_CLARIFY_QUESTION = "어떤 걸 말하는 건지 조금만 더 알려줄래?";

    // 화면 진행 목록에 찾은 건수를 붙이는 검색 단계
    private static final Set<String> COUNTED_STAGES = Set.of("records", "viewer_history", "memory");

    // 도구 호출을 화면 진행 단계 이름으로 바꾼다. requestLongTermMemory처럼 바로 끝나는 전환 도구는 단계로 보이지 않는다(null).
    private static String progressStage(String tool) {
        return switch (tool) {
            case "searchOwnerRecords" -> "records";
            case "searchViewerHistory" -> "viewer_history";
            case "searchLongTermMemory" -> "memory";
            case "getAnalysisProfile" -> "profile";
            case "readConversation" -> "reading";
            default -> null;
        };
    }

    // 질문 뜻을 확인하는 되묻기 답(NOTE 한 문장, 인용 없음). 답변 검증 규칙상 대화 문맥 단계(CHAT_CONTEXT)의 안내 답이다.
    private static Map<String, Object> clarificationAnswer(String text) {
        Map<String, Object> claim = JsonUtils.object();
        claim.put("text", text);
        claim.put("type", "NOTE");
        claim.put("evidenceIds", JsonUtils.array());
        Map<String, Object> uncertainty = JsonUtils.object();
        uncertainty.put("level", "CERTAIN");
        uncertainty.put("reasons", JsonUtils.array());
        uncertainty.put("conflicts", JsonUtils.array());
        uncertainty.put("note", "");
        Map<String, Object> answer = JsonUtils.object();
        answer.put("claims", new ArrayList<Object>(List.of(claim)));
        answer.put("candidates", JsonUtils.array());
        answer.put("uncertainty", uncertainty);
        answer.put("stage", "CHAT_CONTEXT");
        answer.put("reason", "질문이 가리키는 대상을 하나로 정할 수 없어 먼저 확인했어.");
        return answer;
    }

    // 초안과 보완 답변에 같은 사실·인용·근거 단계 검증을 적용한다.
    private Map<String, Object> validateViewerAnswer(Map<String, Object> answer, AnswerEvidence evidence, Set<String> allowed, Set<String> memoryIds, Set<String> profileIds, boolean memoryUsed, boolean profileUsed, Long sessionId) {
        answer = AnswerClaims.normalize(JsonUtils.copy(answer), evidence);
        String stage = JsonUtils.text(answer.get("stage"));
        List<Object> evidenceIds = JsonUtils.list(answer.get("evidenceIds"));
        // 근거 없이 안내(NOTE)만 한 답을 모델이 예전 단계명 CONTEXT로 표시하는 경우가 있다("너 나 알아?" → 이름 안내).
        // 인용이 없으니 대화 문맥 단계(CHAT_CONTEXT)와 같으므로 그 단계로 맞춘다. 근거를 인용한 CONTEXT는 그대로 검증한다.
        if ("CONTEXT".equals(stage) && evidenceIds.isEmpty() && AnswerEvidence.containsOnlyNotes(answer)) {
            stage = "CHAT_CONTEXT";
            answer.put("stage", stage);
        }
        if (("MEMORY".equals(stage) && !memoryUsed)
                || ("PROFILE".equals(stage) && (!profileUsed || !JsonUtils.bool(answer.get("inferred"))))) {
            throw ApiException.badGateway("답변의 근거 단계가 올바르지 않습니다.");
        }
        if (!JsonUtils.isList(answer.get("evidenceIds"))
                || (!"INSUFFICIENT".equals(stage) && evidenceIds.isEmpty()
                        && !("CHAT_CONTEXT".equals(stage) && AnswerEvidence.containsOnlyNotes(answer)))) {
            log.warn("viewer_answer_rejected reason=no_evidence sessionId={} stage={} notesOnly={}",
                    sessionId, stage, AnswerEvidence.containsOnlyNotes(answer));
            throw ApiException.badGateway("답변 근거가 없습니다.");
        }
        for (Object id : evidenceIds) {
            if (!allowed.contains(JsonUtils.text(id))) {
                throw ApiException.badGateway("답변이 제공되지 않은 근거를 참조했습니다.");
            }
        }
        boolean citesMemory = false, citesProfile = false;
        for (Object id : evidenceIds) {
            citesMemory |= memoryIds.contains(JsonUtils.text(id));
            citesProfile |= profileIds.contains(JsonUtils.text(id));
        }
        // MEMORY 단계는 장기기억 저장소에서 검증해 제공한 자료를 실제 인용해야 한다.
        if (("CONTEXT".equals(stage) && (citesMemory || citesProfile))
                || ("MEMORY".equals(stage) && (!citesMemory || citesProfile))
                || ("PROFILE".equals(stage) && !citesProfile)) {
            throw ApiException.badGateway("답변 단계와 실제 인용 근거가 일치하지 않습니다.");
        }
        if (JsonUtils.text(answer.get("answer")).isBlank()) {
            throw ApiException.badGateway("빈 답변입니다.");
        }
        evidence.buildProvenance(answer);
        return answer;
    }

    // 제공한 전체 원문으로 누락을 검토하고, 유효한 수정 지시가 있을 때만 한 번 보완한다.
    private Map<String, Object> reviewViewerAnswer(String owner, String actor, int level, String question,
            Map<String, Object> draft, AnswerEvidence evidence, Map<String, Object> conversationContext,
            Map<String, Object> request, Set<String> memoryIds, Set<String> profileIds,
            boolean memoryUsed, boolean profileUsed, Long sessionId, ViewerAnswerControl control, long[] tokens) {
        long started = System.nanoTime();
        requireNotCancelled(control);
        List<Object> snapshots = evidence.snapshotSources();
        // 재검사 오류와 초안 근거 무효화는 모델 호출 실패의 초안 유지 처리 밖에서 전파한다.
        List<Object> sources = memory.revalidateReliabilitySources(owner, actor, level, snapshots);
        Set<String> available = sourceIds(sources);
        requireCurrentAnswerSources(draft, evidence, available);
        boolean ownerRecords = false;
        for (Object source : sources) {
            if (List.of("SESSION_RAG", "MEMORY", "PROFILE").contains(JsonUtils.text(JsonUtils.path(source, "type")))) ownerRecords = true;
        }
        if (!ownerRecords || (AnswerEvidence.containsOnlyNotes(draft)
                && "CHAT_CONTEXT".equals(JsonUtils.text(draft.get("stage"))))) {
            log.info("answer_review req={} outcome=skipped reason=no_owner_claims_or_sources elapsedMs={}",
                Log.requestNumber(), (System.nanoTime() - started) / 1_000_000);
            requireNotCancelled(control);
            return draft;
        }
        log.info("answer_review req={} outcome=start draftHash={} sourceIds={} citedIds={}",
            Log.requestNumber(), Log.fingerprint(JsonUtils.write(json, draft)), available, draft.get("evidenceIds"));
        Map<String, Object> selected = draft;
        boolean attempted = false;
        try {
            requireNotCancelled(control);
            Map<String, Object> reviewInput = JsonUtils.object();
            reviewInput.put("question", question);
            reviewInput.put("draft", draft);
            reviewInput.put("conversationContext", conversationContext);
            reviewInput.put("sources", sources);
            Ai.Result reviewed = ai.structured("answer", ViewerPrompts.ANSWER_REVIEW, reviewInput, schemas.answerReview());
            tokens[0] += reviewed.inputTokens();
            tokens[1] += reviewed.outputTokens();
            requireNotCancelled(control);
            List<Object> issues = validateReviewIssues(reviewed.data(), draft, sources);
            List<String> issueTypes = new ArrayList<>();
            for (Object issue : issues) issueTypes.add(JsonUtils.text(JsonUtils.path(issue, "type")));
            log.info("answer_review req={} outcome=reviewed issueCount={} issueTypes={} evidenceIds={}",
                Log.requestNumber(), issues.size(), issueTypes, issues.stream().map(issue -> JsonUtils.path(issue, "evidenceIds")).toList());
            if (!issues.isEmpty()) {
                attempted = true;
                // 보완은 수 초가 더 걸려 화면 진행 목록에 "답변 보완" 단계로 따로 보인다.
                control.status("revising");
                log.info("answer_revision req={} outcome=start issueCount={}", Log.requestNumber(), issues.size());
                Map<String, Object> revisionInput = JsonUtils.copy(reviewInput);
                revisionInput.put("issues", issues);
                for (String key : List.of("cloneName", "accessLevel", "viewerName", "persona")) {
                    if (request.containsKey(key)) revisionInput.put(key, request.get(key));
                }
                requireNotCancelled(control);
                Ai.Result revised = ai.structured("answer", ViewerPrompts.KNOWLEDGE_ANSWER + "\n"
                    + KnowledgePrompts.FIXED_SEARCH + "\n" + ViewerPrompts.ANSWER_REVISION,
                    revisionInput, schemas.answer());
                tokens[0] += revised.inputTokens();
                tokens[1] += revised.outputTokens();
                requireNotCancelled(control);
                Map<String, Object> candidate = validateViewerAnswer(revised.data(), evidence, available,
                    memoryIds, profileIds, memoryUsed, profileUsed, sessionId);
                requireCurrentAnswerSources(candidate, evidence, available);
                selected = candidate;
            }
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            // 전송 예외로 감싸진 취소도 초안 유지로 처리하지 않는다.
            requireNotCancelled(control);
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("답변 생성을 중지했습니다.");
            for (Throwable cause = failure.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
                if (cause instanceof CancellationException cancelled) throw cancelled;
            }
            log.warn("answer_review req={} outcome=fallback revisionAttempted={} failureType={}",
                Log.requestNumber(), attempted, failure.getClass().getSimpleName());
        }
        requireNotCancelled(control);
        // 검토·재작성 도중 바뀐 출처는 초안 유지 시에도 저장할 수 없다.
        List<Object> current = memory.revalidateReliabilitySources(owner, actor, level, sources);
        requireCurrentAnswerSources(selected, evidence, sourceIds(current));
        requireNotCancelled(control);
        log.info("answer_revision req={} attempted={} adopted={} finalHash={} citedIds={} elapsedMs={}",
            Log.requestNumber(), attempted, selected != draft, Log.fingerprint(JsonUtils.write(json, selected)),
            selected.get("evidenceIds"), (System.nanoTime() - started) / 1_000_000);
        return selected;
    }

    // 모델의 수정 지시도 실제 제공한 근거와 유효한 문장 번호 안에서만 허용한다.
    private List<Object> validateReviewIssues(Map<String, Object> review, Map<String, Object> draft, List<Object> sources) {
        if (!(review.get("needsRevision") instanceof Boolean)
                || !(review.get("issues") instanceof List<?>)) {
            throw new IllegalArgumentException("검토 결과 형식이 올바르지 않습니다.");
        }
        List<Object> issues = JsonUtils.list(review.get("issues"));
        if (issues.size() > 12 || JsonUtils.bool(review.get("needsRevision")) != !issues.isEmpty()) {
            throw new IllegalArgumentException("검토 결과와 수정 항목이 일치하지 않습니다.");
        }
        Map<String, String> types = new LinkedHashMap<>();
        for (Object source : sources) {
            types.put(JsonUtils.text(JsonUtils.path(source, "id")), JsonUtils.text(JsonUtils.path(source, "type")));
        }
        for (Object issue : issues) {
            String type = JsonUtils.text(JsonUtils.path(issue, "type"));
            Object rawIndex = JsonUtils.path(issue, "claimIndex");
            if (!(rawIndex instanceof Number number) || number.doubleValue() != number.intValue()) {
                throw new IllegalArgumentException("수정 대상 문장 번호가 올바르지 않습니다.");
            }
            int index = number.intValue();
            boolean missing = "MISSING_FACT".equals(type) || "MISSING_INFERENCE".equals(type);
            boolean redundant = "REDUNDANT_CANDIDATES".equals(type);
            if ((!missing && !redundant && !"UNSUPPORTED_CLAIM".equals(type))
                    || ((missing || redundant) && index != 0)
                    || (redundant && JsonUtils.list(draft.get("candidates")).size() < 2)
                    || ("UNSUPPORTED_CLAIM".equals(type) && (index < 1 || index > JsonUtils.list(draft.get("claims")).size()))) {
                throw new IllegalArgumentException("수정 대상이 올바르지 않습니다.");
            }
            TextValidation.modelText(JsonUtils.text(JsonUtils.path(issue, "description")), 2000, "수정 설명");
            if (!(JsonUtils.path(issue, "evidenceIds") instanceof List<?>)) {
                throw new IllegalArgumentException("수정 근거 형식이 올바르지 않습니다.");
            }
            List<Object> ids = JsonUtils.list(JsonUtils.path(issue, "evidenceIds"));
            if (ids.isEmpty() || ids.size() > 128) throw new IllegalArgumentException("수정 근거가 없습니다.");
            boolean ownerFact = false;
            for (Object id : ids) {
                if (!(id instanceof String) || !types.containsKey(id)) {
                    throw new IllegalArgumentException("제공되지 않은 수정 근거입니다.");
                }
                ownerFact |= List.of("SESSION_RAG", "MEMORY").contains(types.get(id))
                        || (("MISSING_INFERENCE".equals(type) || redundant) && "PROFILE".equals(types.get(id)));
            }
            if (!ownerFact) throw new IllegalArgumentException("수정 근거에 소유자 원문 또는 허용된 추론 프로필이 없습니다.");
        }
        return issues;
    }

    private Set<String> sourceIds(List<Object> sources) {
        Set<String> ids = new LinkedHashSet<>();
        for (Object source : sources) ids.add(JsonUtils.text(JsonUtils.path(source, "id")));
        return ids;
    }

    // 삭제·권한 변경·내용 변경으로 인용 또는 해석 근거가 사라지면 저장을 중단한다.
    private void requireCurrentAnswerSources(Map<String, Object> answer, AnswerEvidence evidence, Set<String> available) {
        for (Object source : JsonUtils.list(evidence.buildProvenance(answer).get("sources"))) {
            if (!available.contains(JsonUtils.text(JsonUtils.path(source, "id")))) {
                throw ApiException.conflict("답변 근거가 변경되었습니다. 다시 질문해 주세요.");
            }
        }
    }


  // 성향 분석 점수 한 항목이 근거로 삼은 소유자 원문(value.sourceIds)을 현재 접근 등급으로 다시 확인한다.
  // 반환: basisRecords(최대 PROFILE_BASIS_LIMIT건, 원문 id·content·recordedAt) · hiddenBasisCount(등급 밖이거나 찾을 수 없는 원문 수).
  static final int PROFILE_BASIS_LIMIT = 5;

  private Map<String, Object> profileBasis(String owner, Object sourceIds, int maxAccessLevel) {
    List<Object> records = JsonUtils.array();
    int hidden = 0;
    for (Object value : JsonUtils.list(sourceIds)) {
      if (records.size() >= PROFILE_BASIS_LIMIT) break;
      String id = JsonUtils.text(value);
      Map<String, Object> record = ownerRecord(owner, id.startsWith("memory:") ? "MEMORY" : "SESSION_RAG", id);
      if (record == null || !levelVisible(record.get("access_level"), maxAccessLevel)) {
        hidden++;
        continue;
      }
      Map<String, Object> item = JsonUtils.object();
      item.put("id", id);
      item.put("content", JsonUtils.text(record.get("user_text")));
      item.put("recordedAt", record.get("recorded_at"));
      records.add(item);
    }
    Map<String, Object> basis = JsonUtils.object();
    basis.put("basisRecords", records);
    basis.put("hiddenBasisCount", hidden);
    return basis;
  }

  // 판정 입력에 넣을 성향 출처 설명: 항목 이름·점수·분석 이유. 점수는 0~100.
  private static String profileSummary(Object source) {
    String label = JsonUtils.text(JsonUtils.path(source, "definition", "label"));
    Object score = JsonUtils.path(source, "value", "score");
    String reason = JsonUtils.text(JsonUtils.path(source, "value", "reason"));
    StringBuilder text = new StringBuilder(label.isBlank() ? JsonUtils.text(JsonUtils.path(source, "id")) : label);
    if (score instanceof Number number) text.append(": 점수 ").append(number.longValue()).append("/100");
    if (!reason.isBlank()) text.append(". 분석 이유: ").append(reason);
    return text.toString();
  }

  // 판정 대기 표시. 답변을 먼저 저장·응답하고, 판정은 completeReliability가 저장 뒤에 채운다.
  static final String RELIABILITY_PENDING = "PENDING";

  // 저장할 답변에 넣을 신뢰성 초기값. 사실·추론 문장이 없으면(안내만 한 답) 판정하지 않으므로 바로 최종값을, 있으면 판정 대기(PENDING)를 돌려준다.
  private static Map<String, Object> initialReliability(Map<String, Object> answer) {
    Map<String, Object> result = JsonUtils.object();
    boolean judgeable = false;
    for (Object value : JsonUtils.list(answer.get("claims"))) {
      judgeable |= !"NOTE".equals(JsonUtils.text(JsonUtils.path(value, "type")));
    }
    if (judgeable) {
      result.put("status", RELIABILITY_PENDING);
      return result;
    }
    result.put("score", null);
    result.put("level", null);
    result.put("summary", "기록에서 확인한 주장이 없는 답변이라 신뢰성을 판정하지 않았어요.");
    result.put("claims", JsonUtils.array());
    return result;
  }

  // 답변 검증 직후 시작한 판정(답변 ID별). 판정은 임베딩·저장과 동시에 돌고, completeReliability가 결과를 받아 저장한다.
  // completeReliability를 부르지 않는 경로(중지·저장 실패·내부 점검)에서 남은 항목은 판정이 끝나고 2분 뒤 지운다.
  private final Map<String, CompletableFuture<Map<String, Object>>> judgements = new ConcurrentHashMap<>();
  private static final Executor JUDGE_THREADS = task -> Thread.ofVirtual().name("viewer-reliability").start(task);
  private static final Executor JUDGE_CLEANUP = CompletableFuture.delayedExecutor(2, TimeUnit.MINUTES);

  // 검증을 마친 답변의 신뢰성 판정을 바로 시작한다. 판정 입력은 복사본이라 이후 result가 바뀌어도 섞이지 않는다.
  // 결과: reliability와, 판정이 평가용 원문으로 출처를 넓혔으면 provenance(아니면 null).
  private void startReliability(String messageId, String owner, String actor, int level, String question, Map<String, Object> answer, Map<String, Object> provenance) {
    Map<String, Object> answerCopy = JsonUtils.copy(answer);
    Map<String, Object> provenanceCopy = JsonUtils.copy(provenance);
    String before = JsonUtils.write(json, provenanceCopy);
    CompletableFuture<Map<String, Object>> judging = CompletableFuture.supplyAsync(() -> {
      try (Log.Timing timing = Log.timing("viewer.reliability")) {
        log.info("viewer_reliability_start req={} messageId={}", Log.requestNumber(), messageId);
        Map<String, Object> judged = JsonUtils.object();
        judged.put("reliability", judgeReliability(owner, actor, level, question, answerCopy, provenanceCopy));
        judged.put("provenance", before.equals(JsonUtils.write(json, provenanceCopy)) ? null : provenanceCopy);
        timing.success();
        return judged;
      }
    }, JUDGE_THREADS);
    judgements.put(messageId, judging);
    judging.whenComplete((ignored, failure) -> JUDGE_CLEANUP.execute(() -> judgements.remove(messageId, judging)));
  }

  // 저장된 답변의 신뢰성 판정(PENDING)을 마치고 그 결과를 답변 metadata에 저장한다. 판정할 것이 없으면 null.
  // 판정은 검증 직후 시작돼 있으므로 여기서는 남은 시간만 기다린다(시작한 판정이 없으면 여기서 판정한다).
  // 답변 응답(done) 뒤에 부르므로 답 확정 시간에는 들어가지 않는다. 판정이 실패해도 실패 결과(score null)를 저장해 대기 상태로 남기지 않는다.
  // answer는 읽기만 한다(일반 요청에서는 응답으로 직렬화되는 중에 다른 스레드가 이 메서드를 부른다).
  // 판정이 평가용 원문으로 출처를 넓혔으면 그 출처도 함께 저장한다(근거 조회 API가 현재 권한으로 다시 확인할 수 있게).
  // 반환: messageId·reliability, 출처가 넓어졌으면 provenance (스트림의 reliability 이벤트 내용).
  public Map<String, Object> completeReliability(String owner, String viewer, Long sessionId, String question, Map<String, Object> answer) {
    if (!RELIABILITY_PENDING.equals(JsonUtils.text(JsonUtils.path(answer, "reliability", "status")))) return null;
    String messageId = JsonUtils.text(answer.get("messageId"));
    CompletableFuture<Map<String, Object>> judging = judgements.remove(messageId);
    if (judging == null) {
      startReliability(messageId, owner, viewer, (int) JsonUtils.longValue(answer.get("accessLevel")), question, answer,
          JsonUtils.map(answer.get("provenance")));
      judging = judgements.remove(messageId);
    }
    Map<String, Object> judged = judging.join();
    Map<String, Object> reliability = JsonUtils.map(judged.get("reliability"));
    Object provenance = judged.get("provenance");
    try {
      int updated = evidenceDao.updateViewerAnswerReliability(owner, viewer, sessionId, Long.valueOf(messageId),
          JsonUtils.write(json, reliability), provenance == null ? null : JsonUtils.write(json, provenance));
      if (updated != 1) log.warn("viewer_reliability_not_saved messageId={} updated={}", messageId, updated);
    } catch (RuntimeException failure) {
      log.warn("viewer_reliability_save_failed messageId={} status={}", messageId, failure.getMessage());
    }
    log.info("viewer_reliability_saved messageId={}", messageId);
    Map<String, Object> event = JsonUtils.object();
    event.put("messageId", messageId);
    event.put("reliability", reliability);
    if (provenance != null) event.put("provenance", provenance);
    return event;
  }

  // 종합 신뢰성을 판정한다. 질문·답변 문장·인용 출처(검색 유사도 제외)를 ViewerPrompts.ANSWER_RELIABILITY 기준으로 별도 호출에 넘긴다.
  // 판정 전에 인용 출처와 연결된 문맥 원문을 현재 권한으로 다시 확인해(completeReliabilitySources) 문장별 평가용 근거 묶음(evaluationEvidenceIds)을 만든다.
  // 반환: score(0~100)·level(서버가 score로 정함: 75 이상 HIGH, 50 이상 MEDIUM, 그 밖 LOW)·summary·claims(문장별 verdict·note)·inputTokens·outputTokens.
  // 판정되면 provenance의 sources·routes를 평가에 쓴 원문 기준으로 바꾼다(호출한 쪽이 판정 결과와 함께 저장한다).
  // 사실·추론 문장이 없으면(안내만 한 답) 판정하지 않고, 판정 호출이 실패하면 score가 null인 결과를 돌려준다.
  private Map<String, Object> judgeReliability(String owner, String actor, int level, String question, Map<String, Object> answer, Map<String, Object> provenance) {
    Map<String, Object> result = JsonUtils.object();
    List<Object> claims = JsonUtils.array();
    boolean judgeable = false;
    int index = 0;
    for (Object value : JsonUtils.list(answer.get("claims"))) {
      index++;
      Map<String, Object> claim = JsonUtils.object();
      claim.put("index", index);
      claim.put("type", JsonUtils.text(JsonUtils.path(value, "type")));
      claim.put("text", JsonUtils.text(JsonUtils.path(value, "text")));
      claim.put("evidenceIds", JsonUtils.list(JsonUtils.path(value, "evidenceIds")));
      judgeable |= !"NOTE".equals(claim.get("type"));
      claims.add(claim);
    }
    if (!judgeable) {
      result.put("score", null);
      result.put("level", null);
      result.put("summary", "기록에서 확인한 주장이 없는 답변이라 신뢰성을 판정하지 않았어요.");
      result.put("claims", JsonUtils.array());
      return result;
    }
    try {
    List<Object> verified = memory.revalidateReliabilitySources(owner, actor, level,
        JsonUtils.list(provenance.get("sources")));
    Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
    for (Object value : verified) byId.put(JsonUtils.text(JsonUtils.path(value, "id")), JsonUtils.map(value));
    for (Object value : claims) {
        Map<String, Object> claim = JsonUtils.map(value);
        Set<String> evaluationIds = new LinkedHashSet<>();
        for (Object idValue : JsonUtils.list(claim.get("evidenceIds"))) {
            String id = JsonUtils.text(idValue);
            Map<String, Object> source = byId.get(id);
            if (source == null) continue;
            evaluationIds.add(id);
            for (Object related : JsonUtils.list(source.get("contextIds"))) {
                String relatedId = JsonUtils.text(related);
                if (byId.containsKey(relatedId)) evaluationIds.add(relatedId);
            }
        }
        claim.put("evaluationEvidenceIds", new ArrayList<>(evaluationIds));
        log.info("reliability_claim_evidence req={} index={} citedIds={} evaluationIds={}",
            Log.requestNumber(), claim.get("index"), claim.get("evidenceIds"), evaluationIds);
    }
    List<Object> sources = JsonUtils.array();
    for (Object value : verified) {
      Map<String, Object> source = JsonUtils.object();
      for (String key : List.of("id", "type", "content", "userText", "assistantText", "position", "contextOf", "contextIds")) {
        Object field = JsonUtils.path(value, key);
        if (field != null) source.put(key, field);
      }
      // 성향 출처는 저장 형태(definition·value)에 본문이 없어, 항목·점수·분석 이유와 점수 근거 원문을 넣는다.
      if ("PROFILE".equals(JsonUtils.text(source.get("type")))) {
        source.put("content", profileSummary(value));
        List<Object> basis = JsonUtils.array();
        for (Object record : JsonUtils.list(profileBasis(owner, JsonUtils.path(value, "value", "sourceIds"), level).get("basisRecords")))
          basis.add(JsonUtils.text(JsonUtils.path(record, "content")));
        source.put("basisRecords", basis);
      }
      sources.add(source);
    }
    Map<String, Object> input = JsonUtils.object();
    input.put("question", question);
    input.put("claims", claims);
    input.put("sources", sources);
    input.put("uncertainty", answer.get("uncertainty"));
    input.put("candidates", JsonUtils.list(answer.get("candidates")));
      Ai.Result judged = ai.structured("answer", ViewerPrompts.ANSWER_RELIABILITY, input, schemas.reliability());
      Map<String, Object> data = judged.data();
      int score = Math.max(0, Math.min(100, (int) JsonUtils.longValue(data.get("score"))));
      result.put("score", score);
      result.put("level", score >= 75 ? "HIGH" : score >= 50 ? "MEDIUM" : "LOW");
      result.put("summary", JsonUtils.text(data.get("summary")));
      List<Object> verdicts = JsonUtils.array();
      for (Object value : JsonUtils.list(data.get("claims"))) {
        long claimIndex = JsonUtils.longValue(JsonUtils.path(value, "index"));
        if (claimIndex < 1 || claimIndex > index) continue;
        Map<String, Object> verdict = JsonUtils.object();
        verdict.put("index", claimIndex);
        verdict.put("verdict", JsonUtils.text(JsonUtils.path(value, "verdict")));
        verdict.put("note", JsonUtils.text(JsonUtils.path(value, "note")));
        verdicts.add(verdict);
      }
      result.put("claims", verdicts);
      result.put("inputTokens", judged.inputTokens());
      result.put("outputTokens", judged.outputTokens());
      // 평가에 사용한 원문도 기존 근거 조회 API에서 현재 권한으로 다시 확인할 수 있게 보존한다.
      provenance.put("sources", verified);
      for (Object value : JsonUtils.list(provenance.get("routes"))) {
          Map<String, Object> route = JsonUtils.map(value);
          long count = verified.stream().filter(source -> JsonUtils.text(JsonUtils.path(source, "type"))
              .equals(JsonUtils.text(route.get("type")))).count();
          route.put("citedCount", count);
          route.put("availableCount", Math.max(JsonUtils.longValue(route.get("availableCount")), count));
          if (count > 0) route.put("status", "USED");
      }
    } catch (RuntimeException failure) {
      log.warn("viewer_reliability_failed status={}", failure.getMessage());
      result.put("score", null);
      result.put("level", null);
      result.put("summary", "종합 신뢰성을 판정하지 못했어요.");
      result.put("claims", JsonUtils.array());
    }
    return result;
  }

  // SESSION_RAG는 원문 ID, MEMORY는 'memory:' 접두사 뒤의 장기기억 ID로 소유자 기록을 조회한다.
  private Map<String, Object> ownerRecord(String owner, String type, String id) {
    try {
      return "MEMORY".equals(type)
          ? evidenceDao.selectOwnerMemory(Long.valueOf(id.replaceFirst("^memory:", "")), owner)
          : evidenceDao.selectOwnerRecord(Long.valueOf(id), owner);
    } catch (NumberFormatException invalidId) {
      return null;
    }
  }

  // L4는 등급과 무관하게 볼 수 있고, 그 밖에는 분류된 등급이 허용 등급 이하일 때만 볼 수 있다(미분류는 가린다).
  private static boolean levelVisible(Object accessLevel, int maxAccessLevel) {
    if (maxAccessLevel >= ConversationAccessService.OWNER_LEVEL) return true;
    try {
      return accessLevel != null && Integer.parseInt(accessLevel.toString()) <= maxAccessLevel;
    } catch (NumberFormatException unclassified) {
      return false;
    }
  }

  // 현재 문맥과 검색 도구를 이용해 대변인 답변을 생성하고 원문을 보존한다.
  // maxAccessLevel(1~4)보다 높은 등급이나 등급 미분류 자료는 검색·프로필 조회 단계에서 제외하고, 답변 규칙에도 전달한다.
  // control이 알리는 진행 단계: searching(답변 전 검색) → thinking(AI 판단) → viewer_history·memory·profile(도구 검색) → checking(검증·저장).
  // 중지 여부는 AI 호출·도구 실행 사이와 저장 직전에 확인한다. 저장을 시작한 뒤에는 중지되지 않는다.
  public Map<String, Object> generateAndSaveAnswer(String user, String actor, Long sessionId, String question, int maxAccessLevel, ViewerAnswerControl control) {
    try (Log.Timing timing = Log.timing("viewer.answer")) {
      Map<String, Object> result = answerInternal(user, actor, sessionId, question, maxAccessLevel, control);
      timing.success();
      return result;
    }
  }

  private Map<String, Object> answerInternal(String user, String actor, Long sessionId, String question, int maxAccessLevel, ViewerAnswerControl control) {
    Instant receivedAt = Instant.now();
    // 화면이 바로 "질문 이해" 단계를 그리도록 첫 진행 알림을 보낸다(대화 문맥 준비·검색 계획까지 이 단계다).
    control.status("planning");
    TextValidation.text(question, 4000, "질문");
    if (maxAccessLevel < 1 || maxAccessLevel > ConversationAccessService.OWNER_LEVEL) {
      throw ApiException.badGateway("접근 등급이 올바르지 않습니다.");
    }
    Map<String, Object> row = records.requireMember(user);
    // 최신 대화뿐 아니라 본인의 이전 대화에도 이어서 질문할 수 있다.
    Map<String, Object> context = getConversationHistory(user, actor, sessionId, maxAccessLevel);
    if (!sessionId.toString().equals(JsonUtils.text(context.get("sessionId"))))
      throw new ApiException(404, "대화를 찾을 수 없습니다.");
    if (!JsonUtils.bool(context.get("continuable")))
      throw ApiException.conflict("접근 범위가 바뀌어 이 대화는 이어갈 수 없어요. 새 대화를 시작해 주세요.");
    long version = JsonUtils.longValue(context.get("version"));
    List<Object> input = JsonUtils.array();
    HashSet<String> allowed = new HashSet<>();
    AnswerEvidence evidence = new AnswerEvidence();
    long start = System.nanoTime();
    Map<String, Object> conversationContext = contexts.prepareConversationContext(sessionId);
    Log.conversationContext("viewer", sessionId, conversationContext);
    KnowledgeToolSession knowledgeTools = cloneTools.createKnowledgeToolSession(user, actor, sessionId, maxAccessLevel, true,
        () -> SearchPlan.prepareForViewer(ai, schemas, question, conversationContext, control::isCancelled));
    Map<String, Object> request = JsonUtils.object();
    request.put("cloneName", row.get("name").toString());
    request.put("accessLevel", maxAccessLevel);
    // 지금 대화 중인 정보이용자의 회원 이름. "너 나 알아?"에 이 이름으로 소유자 기록을 검색하고, 기록이 없으면 모른다고 답한다.
    // 소유자가 붙인 그룹 이름은 소유자만 보는 분류라 넣지 않는다.
    Object viewerName = records.requireMember(actor).get("name");
    if (viewerName != null && !viewerName.toString().isBlank()) request.put("viewerName", viewerName.toString());
    // 말투 카드: 소유자 분석의 언어·표현 점수로 만든 지시문. 표현 방식에만 쓰고 근거로 인용하지 않는다(ViewerPrompts [말투 카드 persona]).
    List<String> style = cloneTools.getSpeakingStyleInstructions(user);
    if (!style.isEmpty()) request.put("persona", Map.of("style", style));
    log.info("viewer_persona sessionId={} styleLines={}", sessionId, style.size());
    request.putAll(conversationContext);
    for (String field : List.of("recent", "summaries")) {
      String type = "recent".equals(field) ? "CHAT_CONTEXT" : "SUMMARY";
      evidence.markSourceTypeChecked(type);
      for (Object source : JsonUtils.list(request.get(field))) {
        String id = JsonUtils.text(JsonUtils.path(source, "id"));
        Map<String, Object> detail = JsonUtils.copy(JsonUtils.map(source));
        detail.put("scope", "VIEWER_CONVERSATION");
        evidence.add(type, id, detail);
        allowed.add(id);
      }
    }
    request.put("question", question);
    input.add(Map.of("role", "user", "content", JsonUtils.write(json, request)));
    List<Object> trace = JsonUtils.array();
    HashSet<String> memoryIds = new HashSet<String>();
    // 기억 검색 도구가 최근 원문에서 찾은 id. 장기 기억이 아니므로 근거 경로는 SESSION_RAG로 표시한다.
    HashSet<String> profileIds = new HashSet<String>();
    boolean memoryUsed = false, profileUsed = false;
    long inTokens = 0, outTokens = 0;
    KnowledgeResults knowledgeResults = new KnowledgeResults();
    Map<String, Object> finalAnswer = null;
    // 검색어 생성이 질문의 지시 대상을 하나로 정하지 못했다고 답하면, 추측 검색이나 근거 약한 답 대신 그 되묻기로 바로 답한다.
    // 답변 모델·검토·판정을 돌리지 않으므로 빠르고, 정보이용자가 대상을 밝히면 다음 질문에서 그 문맥으로 검색한다.
    SearchPlan plan = knowledgeTools.searchPlan();
    if (plan.askBack()) {
      String text = plan.clarifyQuestion().isBlank() ? DEFAULT_CLARIFY_QUESTION : plan.clarifyQuestion();
      finalAnswer = clarificationAnswer(text);
      log.info("viewer_ask_back req={} generated={}", Log.requestNumber(), !plan.clarifyQuestion().isBlank());
    }
    for (int step = 0; step <= KnowledgeToolSession.TOOL_CALL_LIMIT && finalAnswer == null; step++) {
      requireNotCancelled(control);
      Map<String, ToolCallback> callbacks = step < KnowledgeToolSession.TOOL_CALL_LIMIT ? knowledgeTools.tools() : Map.of();
      List<Object> outputs;
      if (step == 0 && callbacks.containsKey("searchOwnerRecords")) {
        // 모든 질문의 첫 도구가 소유자 기록 검색이라, 모델이 검색을 정하는 첫 왕복 없이 서버가 같은 호출을 먼저 실행한다.
        // 모델이 직접 부른 것과 같은 도구·예산·권한 검사를 거치고, 입력에도 같은 호출·결과 쌍으로 남는다.
        outputs = List.of(Map.of("type", "function_call", "call_id", "prefetch_search_owner_records",
            "name", "searchOwnerRecords", "arguments", "{\"cursor\":\"\"}"));
        log.info("viewer_prefetch req={} tool=searchOwnerRecords", Log.requestNumber());
      } else {
        control.status("thinking");
        List<Map<String, Object>> tools = new ArrayList<>();
        for (ToolCallback callback : callbacks.values()) tools.add(cloneTools.descriptor(callback));
        // 모델 응답은 스트림으로 받는다. 중지하면 받는 도중에도 연결을 바로 끊는다.
        // 받는 동안 답변 문장을 "검증 전 초안"으로 화면에 흘려보내고, 검증·저장을 마친 답변(done)이 초안을 대신한다.
        ClaimTextStream drafts = new ClaimTextStream(json, control::draft);
        Map<String, Object> response =
            ai.streamRespond(ViewerPrompts.KNOWLEDGE_ANSWER + "\n" + KnowledgePrompts.FIXED_SEARCH, KnowledgeResults.compactModelInput(json, input), schemas.answer(), tools,
                drafts::accept, control::isCancelled);
        requireNotCancelled(control);
        if (!"completed".equals(JsonUtils.text(response.get("status")))) {
          throw ApiException.badGateway("도구 응답이 완료되지 않았습니다.");
        }
        inTokens += JsonUtils.longValue(JsonUtils.path(response, "usage", "input_tokens"));
        outTokens += JsonUtils.longValue(JsonUtils.path(response, "usage", "output_tokens"));
        outputs = JsonUtils.list(response.get("output"));
        boolean called = false;
        for (Object output : outputs) {
          if ("function_call".equals(JsonUtils.text(JsonUtils.path(output, "type")))) {
            called = true;
          }
        }
        if (!called) {
          Map<String, Object> candidate = OpenAiClient.parseStructuredOutput(json, response);
          finalAnswer = candidate;
          break;
        }
      }
      // Preserve all output items, including reasoning items, when continuing a Responses tool
      // turn.
      for (Object output : outputs) {
        input.add(output);
      }
      for (Object outputValue : outputs) {
        Map<String, Object> output = JsonUtils.map(outputValue);
        if ("function_call".equals(JsonUtils.text(output.get("type")))) {
          String tool = JsonUtils.text(output.get("name"));
          Object args;
          try {
            Object parsedArgs = json.readValue(JsonUtils.text(output.get("arguments")), Object.class);
            if (!JsonUtils.isMap(parsedArgs)) throw new IllegalArgumentException("도구 인자는 객체여야 합니다.");
            args = JsonUtils.map(parsedArgs);
          } catch (Exception e) {
            throw ApiException.badGateway("도구 인자 JSON 오류입니다.");
          }
          ToolCallback callback = callbacks.get(tool);
          if (callback == null) {
            throw ApiException.badGateway("현재 검색 단계에서 허용되지 않은 도구입니다.");
          }
          String toolStage = progressStage(tool);
          if (toolStage != null) control.status(toolStage);
          Object data;
          try {
            data = json.readValue(callback.call(JsonUtils.write(json, args)), Object.class);
          } catch (ApiException failure) {
            throw failure;
          } catch (Exception failure) {
            throw ApiException.badGateway("도구 결과 JSON 오류입니다.");
          }
          // 검색 단계는 찾은 건수를 화면 진행 목록에 붙인다. 오류·제한 응답(목록이 아닌 결과)은 건수를 붙이지 않는다.
          if (toolStage != null && COUNTED_STAGES.contains(toolStage) && data instanceof List<?> items) {
            control.found((int) items.stream().filter(item -> !JsonUtils.text(JsonUtils.path(item, "id")).isEmpty()).count());
          }
          if ("getAnalysisProfile".equals(tool)) {
            evidence.markSourceTypeChecked("PROFILE");
            Map<String, Object> profileData = JsonUtils.map(data);
            if (!JsonUtils.bool(profileData.get("limited")) && !JsonUtils.bool(profileData.get("failed"))) {
              for (String code : profileData.keySet()) {
                allowed.add(code);
                profileIds.add(code);
                evidence.add("PROFILE", code, profileData.get(code));
              }
              profileUsed = true;
            }
          } else if (!"requestLongTermMemory".equals(tool)) {
            knowledgeResults.add(data, null);
            String checkedType = "searchViewerHistory".equals(tool) ? "VIEWER_RAG"
                : "searchLongTermMemory".equals(tool) ? "MEMORY" : "SESSION_RAG";
            evidence.markSourceTypeChecked(checkedType);
            if ("searchLongTermMemory".equals(tool)) memoryUsed = true;
            for (Object item : JsonUtils.list(data)) {
              String id = JsonUtils.text(JsonUtils.path(item, "id"));
              if (id.isEmpty() || JsonUtils.bool(JsonUtils.path(item, "requiresRead"))) continue;
              String type = id.startsWith("viewer:") ? "VIEWER_RAG" : id.startsWith("memory:") ? "MEMORY" : "SESSION_RAG";
              allowed.add(id);
              evidence.add(type, id, item);
              if ("MEMORY".equals(type)) memoryIds.add(id);
            }
          }
          Map<String, Object> traced = JsonUtils.object();
          traced.put("tool", tool);
          traced.put("arguments", args);
          traced.put("result", data);
          trace.add(traced);
          input.add(
              Map.of(
                  "type",
                  "function_call_output",
                  "call_id",
                  JsonUtils.text(output.get("call_id")),
                  "output",
                  JsonUtils.write(json, data)));
        }
      }
    }
    if (finalAnswer == null) {
      throw ApiException.badGateway("도구 호출 한도를 초과했습니다.");
    }
    requireNotCancelled(control);
    control.status("checking");
    // 문장별 사실·추론과 불확실성을 검증하고 answer·evidenceIds·inferred를 계산한 뒤 기존 단계 검증을 적용한다.
    finalAnswer = validateViewerAnswer(finalAnswer, evidence, allowed, memoryIds, profileIds, memoryUsed, profileUsed, sessionId);
    long[] reviewTokens = new long[2];
    finalAnswer = reviewViewerAnswer(user, actor, maxAccessLevel, question, finalAnswer, evidence,
        conversationContext, request, memoryIds, profileIds, memoryUsed, profileUsed, sessionId, control, reviewTokens);
    inTokens += reviewTokens[0];
    outTokens += reviewTokens[1];
    knowledgeResults.log(JsonUtils.list(finalAnswer.get("evidenceIds")).size());
    knowledgeTools.logSummary();
    int facts = 0, inferences = 0, profileCitations = 0;
    for (Object claim : JsonUtils.list(finalAnswer.get("claims"))) {
      if ("FACT".equals(JsonUtils.text(JsonUtils.path(claim, "type")))) facts++;
      if ("INFERENCE".equals(JsonUtils.text(JsonUtils.path(claim, "type")))) inferences++;
    }
    for (Object id : JsonUtils.list(finalAnswer.get("evidenceIds"))) {
      if ("PROFILE".equals(evidence.typeOf(JsonUtils.text(id)))) profileCitations++;
    }
    log.info("answer_structure req={} stage={} facts={} inferences={} profileCitations={} candidates={}",
        Log.requestNumber(), finalAnswer.get("stage"), facts, inferences, profileCitations,
        JsonUtils.list(finalAnswer.get("candidates")).size());
    log.info("answer_evidence req={} mode=viewer sessionId={} ids={}", Log.requestNumber(), sessionId, finalAnswer.get("evidenceIds"));
    Map<String, Object> result = JsonUtils.copy(finalAnswer);
    result.put("accessLevel", maxAccessLevel);
    result.put("provenance", evidence.buildProvenance(finalAnswer));
    // 종합 신뢰성: 인용 출처가 답변 문장을 얼마나 뒷받침하는지 별도 호출로 판정한다(답변 호출이 스스로 채점하지 않게).
    // 판정(평균 3초)과 판정용 근거 재확인(DB)이 답 확정을 붙잡지 않도록 대기(PENDING)로 저장하고, 응답 뒤 completeReliability가 채운다.
    // 판정은 여기서 바로 시작해 아래 임베딩·저장과 동시에 돈다.
    // 그래서 metrics의 토큰에는 판정 호출이 들어가지 않는다(판정 토큰은 reliability.inputTokens·outputTokens).
    result.put("reliability", initialReliability(finalAnswer));
    // 화면이 출처 원문(FR-069)을 다시 조회할 수 있도록 저장 전에 답변 ID를 정해 응답에 싣는다. 판정도 이 ID로 찾는다.
    Long messageId = records.getNextSequenceValue("session_messages", "id");
    result.put("messageId", messageId.toString());
    if (RELIABILITY_PENDING.equals(JsonUtils.text(JsonUtils.path(result, "reliability", "status"))))
      startReliability(messageId.toString(), user, actor, maxAccessLevel, question, finalAnswer, JsonUtils.map(result.get("provenance")));
    // 검색어 생성(SearchPlan) 호출 토큰은 답변 토큰에 함께 넣는다.
    SearchPlan searchPlan = knowledgeTools.existingPlan();
    if (searchPlan != null) {
      inTokens += searchPlan.inputTokens();
      outTokens += searchPlan.outputTokens();
    }
    requireNotCancelled(control);
    result.put("trace", trace);
    Map<String, Object> metrics = JsonUtils.object();
    metrics.put("inputTokens", inTokens);
    metrics.put("outputTokens", outTokens);
    metrics.put("elapsedMs", (System.nanoTime() - start) / 1_000_000);
    result.put("metrics", metrics);
    String answerText = JsonUtils.text(result.get("answer"));
    Instant answeredAt = Instant.now();
    // 정보이용자 이력은 현재 대화방 검색에만 쓰고 소유자 장기기억에는 넣지 않는다.
    float[] prepared = null;
    try {
      prepared = ai.embed(List.of(MessageWriter.formatConversationContent(question, answerText))).getFirst();
    } catch (ApiException failure) {
      log.warn(
          "viewer_embedding_deferred sessionId={} status={}", sessionId, failure.getMessage());
    }
    float[] vector = prepared;
    // 저장 직전에 최종 인용 근거가 삭제·권한 변경·내용 변경으로 사라지지 않았는지 다시 확인한다.
    requireNotCancelled(control);
    List<Object> finalSources = JsonUtils.list(evidence.buildProvenance(finalAnswer).get("sources"));
    requireCurrentAnswerSources(finalAnswer, evidence,
        sourceIds(memory.revalidateReliabilitySources(user, actor, maxAccessLevel, finalSources)));
    // 화면이 답변 위에 "기록 3건 확인 · 6.1초"처럼 접어 두는 진행 단계 요약. 다시 연 대화에서도 보이도록 답변과 함께 저장한다.
    Map<String, Object> progress = control.progress();
    Map<String, Object> savedProgress = JsonUtils.object();
    savedProgress.put("steps", progress.get("steps"));
    savedProgress.put("totalMs", progress.get("elapsedMs"));
    result.put("progress", savedProgress);
    // 여기서부터는 중지 요청을 받지 않는다. 이미 중지됐으면 질문·답변을 저장하지 않고 끝낸다.
    if (!control.beginSave()) throw new CancellationException("답변 생성을 중지했습니다.");
    memory.requireAccess(user, actor, maxAccessLevel);
    tx.executeWithoutResult(
        transaction -> {
          Map<String, Object> selected = lockViewerSession(user, actor, sessionId);
          if (JsonUtils.longValue(JsonUtils.parseMap(json, selected.get("analysis")).get("version")) != version)
            throw ApiException.conflict("대화가 변경되었습니다. 다시 질문해 주세요.");
          Map<String, Object> next = JsonUtils.parseMap(json, selected.get("analysis"));
          next.put("version", version + 1);
          messages.insertConversationPair(
              messageId,
              user,
              actor,
              sessionId,
              "viewer",
              (int) version + 1,
              question,
              answerText,
              vector,
              receivedAt,
              answeredAt,
              false,
              result);
          sessionDao.updateSessionAnalysis(sessionId, JsonUtils.write(json, next));
        });
    contexts.synchronizeConversationContext(sessionId);
    // 측정 스크립트(agg.mjs)가 답변 요청 번호와 나중에 도는 판정(viewer.reliability)을 답변 ID로 잇는다.
    log.info("viewer_answer_saved req={} messageId={}", Log.requestNumber(), messageId);
    // 대화가 3쌍이 되면 첫 3쌍으로 대화 제목을 만든다(소유자 대화의 OWNER_CHAT_TITLE과 같은 방식). 새로 정한 제목은 화면이 사이드바에 바로 반영한다.
    if (version + 1 >= TITLE_TURNS) {
      String title = generateAndSaveTitleIfMissing(user, actor, sessionId);
      if (title != null) result.put("title", title);
    }
    return result;
  }

  // 아직 제목이 없는 대변인 대화에 첫 3쌍(질문·답변)으로 VIEWER_CHAT_TITLE 제목을 만들어 저장하고 반환한다.
  // 이미 제목이 있으면 다시 만들지 않는다(null). 생성·검증에 실패해도 답변은 이미 저장됐으므로 로그만 남기고 다음 질문 때 다시 시도한다.
  private String generateAndSaveTitleIfMissing(String owner, String viewer, Long sessionId) {
    try {
      Map<String, Object> session = sessionDao.selectViewerSession(sessionId, owner, viewer);
      if (session == null || !JsonUtils.text(session.get("topic")).isBlank()) return null;
      List<Map<String, Object>> turns = messageDao.selectAllViewerMessages(owner, viewer, sessionId);
      if (turns.size() < TITLE_TURNS) return null;
      String title = titles.generateTitle(ViewerPrompts.VIEWER_CHAT_TITLE, turns, List.of());
      int length = title.codePointCount(0, title.length());
      if (length < 5 || length > 20) {
        log.warn("viewer_title_rejected sessionId={} length={}", sessionId, length);
        return null;
      }
      return sessionDao.updateViewerSessionAutoTopic(owner, viewer, sessionId, title) == 1 ? title : null;
    } catch (RuntimeException failure) {
      log.warn("viewer_title_failed sessionId={} status={}", sessionId, failure.getMessage());
      return null;
    }
  }

  // 스트림 질문이 중지됐으면 남은 AI 호출·도구 실행을 하지 않고 끝낸다.
  private static void requireNotCancelled(ViewerAnswerControl control) {
    if (control.isCancelled()) throw new CancellationException("답변 생성을 중지했습니다.");
  }
}
