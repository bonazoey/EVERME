package com.example.everme.conversation.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.access.service.ConversationAccessService;
import com.example.everme.common.JsonUtils;
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.member.service.MemberDataService;
import com.fasterxml.jackson.databind.ObjectMapper;

// 소유자·대변인 대화방의 목록·상세 조회, 제목 변경, 생성·비활성화, 내보내기를 관리한다.
// 답변 생성 흐름은 OwnerConversationService·ViewerConversationService가 맡는다.
@Service
public class SessionService {
  // 상수
  private static final Logger log = LoggerFactory.getLogger(SessionService.class);

  // 필드
  private final SessionsDao sessionsDao;
  private final SessionMessagesDao sessionMessagesDao;
  private final MemoryDao memoryDao;
  private final MemberDataService memberDataService;
  private final ContextService contextService;
  private final ObjectMapper json;
  private final TransactionTemplate tx;

  // 생성자
  public SessionService(SessionsDao sessionsDao, SessionMessagesDao sessionMessagesDao, MemoryDao memoryDao,
      MemberDataService memberDataService, ContextService contextService, ObjectMapper json, TransactionTemplate tx) {
    this.sessionsDao = sessionsDao;
    this.sessionMessagesDao = sessionMessagesDao;
    this.memoryDao = memoryDao;
    this.memberDataService = memberDataService;
    this.contextService = contextService;
    this.json = json;
    this.tx = tx;
  }

  // 소유자의 대화 세션 목록을 조회한다.
  public List<QueryResponse.Session> getOwnerConversations(String user) {
    List<QueryResponse.Session> sessions = new ArrayList<>();
    for (Map<String, Object> row : sessionsDao.selectAllOwnerSessions(user)) {
      sessions.add(QueryResponse.Session.from(row));
    }
    return sessions;
  }

  // 세션의 원문과 분석 초안을 조회한다.
  public Map<String, Object> getOwnerConversation(String user, Long batch) {
    Map<String, Object> row = memberDataService.requireOwnerSession(user, batch);
    Map<String, Object> r = new LinkedHashMap<>(row);
    r.put("analysis", JsonUtils.parse(json, row.get("analysis")));
    List<Map<String, Object>> turns = sessionMessagesDao.selectAllSessionMessages(batch);
    r.put("turns", turns);
    // 첫 발언 전에 AI가 던진 추천 질문은 대화방을 다시 열 때 첫 AI 말풍선으로 보여 준다.
    if (!turns.isEmpty()) {
      String openingQuestion = ownerOpeningQuestion(turns.getFirst());
      if (!openingQuestion.isBlank())
        r.put("openingQuestion", openingQuestion);
    }
    return r;
  }

  // 회원의 대화방·메시지·기억을 내려받을 JSON 구조로 모은다.
  @Transactional(readOnly = true)
  public Map<String, Object> exportOwnerConversations(String email) {
    List<Map<String, Object>> conversations = new ArrayList<>();
    for (Map<String, Object> session : sessionsDao.selectAllOwnerSessions(email)) {
      Long id = ((Number) session.get("id")).longValue();
      List<Map<String, Object>> turns = new ArrayList<>();
      for (Map<String, Object> message : sessionMessagesDao.selectAllSessionMessages(id)) {
        Map<String, Object> turn = new LinkedHashMap<>();
        turn.put("id", message.get("id"));
        turn.put("createdAt", message.get("created_at"));
        turn.put("user", message.get("user_text"));
        turn.put("assistant", message.get("assistant_text"));
        turns.add(turn);
      }
      Map<String, Object> conversation = new LinkedHashMap<>();
      conversation.put("id", id);
      conversation.put("title", session.get("topic"));
      conversation.put("createdAt", session.get("created_at"));
      conversation.put("messages", turns);
      conversations.add(conversation);
    }
    return Map.of("formatVersion", 1, "exportedAt", Instant.now(), "conversations", conversations,
        "memories", memoryDao.selectAllExportMemories(email));
  }

  // 본인 대화방 제목을 변경한다. 제목의 빈 값·길이는 TitleRequest(@NotBlank, @Size)에서 검증한다.
  public void renameOwnerSession(String email, Sessions session) {
    // 소유자는 요청 값이 아니라 인증된 회원으로 정한다.
    session.setOwnerEmail(email);
    session.setTopic(session.getTopic().trim());
    if (sessionsDao.updateOwnerSessionTopic(session) == 0) {
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    }
  }

  // 논리 삭제: 본인 대화방을 비활성화하고 대화 문맥에서도 제외한다.
  public void deactivateOwnerSession(String email, Long sessionId) {
    tx.executeWithoutResult(status -> {
      if (sessionsDao.deleteOwnerSession(ownerSession(email, sessionId, null)) == 0)
        throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      contextService.deactivateSession(sessionId);
    });
  }

  // 새 대화의 첫 발언을 받으면 답변 생성 전에 빈 대화방을 만든다. 화면이 대화방 ID로 작성 중인 답변을 추적할 수 있게 한다.
  // 임시 제목 표시(topicSource=provisional)를 남겨 첫 답변 저장과 3쌍 이후 자동 제목 확정이 새 대화와 같게 동작한다.
  Long createOwnerSession(String email, String topic) {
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
  void discardEmptyOwnerSession(String email, Long sessionId) {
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

  // 저장된 메시지 행의 metadata에서 첫 발언 전 추천 질문을 읽는다. 없으면 빈 문자열이다.
  String ownerOpeningQuestion(Map<String, Object> message) {
    Map<String, Object> metadata = JsonUtils.parseMap(json, message.get("metadata"));
    return JsonUtils.text(JsonUtils.path(metadata, "response", "openingQuestion"));
  }

  // 첫 발언(추천 질문으로 시작했으면 그 질문)의 앞 30자로 임시 제목을 만든다. 짧은 답보다 질문이 대화를 잘 나타낸다.
  static String ownerProvisionalTopic(String firstUserText, String openingQuestion) {
    String titleSource = openingQuestion == null || openingQuestion.isBlank() ? firstUserText : openingQuestion;
    String compact = titleSource.strip().replaceAll("\\s+", " ");
    return compact.substring(0, compact.offsetByCodePoints(0,
        Math.min(30, compact.codePointCount(0, compact.length()))));
  }

  // DAO에 넘길 소유자 대화방 엔티티를 만든다. 주제가 필요 없는 삭제에는 topic에 null을 넘긴다.
  static Sessions ownerSession(String ownerEmail, Long sessionId, String topic) {
    Sessions session = new Sessions();
    session.setSessionId(sessionId);
    session.setOwnerEmail(ownerEmail);
    session.setTopic(topic);
    return session;
  }

  // ---- 대변인(정보이용자) 대화방 ----

  // 본인 대변인 대화 제목을 변경한다. 클론 권한 철회 후에도 본인 기록은 관리할 수 있다.
  public void renameViewerSession(String owner, String viewer, Sessions session) {
    String title = session.getTopic() == null ? "" : session.getTopic().trim();
    if (title.isEmpty() || title.length() > 1000) throw ApiException.badRequest("대화 제목을 확인해 주세요.");
    if (sessionsDao.updateViewerSessionTopic(owner, viewer, session.getSessionId(), title) != 1)
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
  }

  // 본인 대화와 문맥을 같은 트랜잭션에서 논리 비활성화한다.
  public void deactivateViewerSession(String owner, String viewer, Long sessionId) {
    tx.executeWithoutResult(status -> {
      lockViewerSession(owner, viewer, sessionId);
      if (sessionsDao.deleteViewerSession(owner, viewer, sessionId) != 1)
        throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      contextService.deactivateSession(sessionId);
    });
  }

  // 삭제는 소유자 분석 상태에 의존하지 않는다. 버전을 올려 생성 중인 답변의 저장도 차단한다.
  public boolean deactivateViewerMessage(String owner, String viewer, Long sessionId, Long messageId) {
    return Boolean.TRUE.equals(tx.execute(status -> {
      Map<String, Object> session = lockViewerSession(owner, viewer, sessionId);
      if (sessionMessagesDao.deleteViewerMessage(owner, viewer, sessionId, messageId) != 1)
        throw new ApiException(404, "메시지를 찾을 수 없습니다.");
      Map<String, Object> details = JsonUtils.parseMap(json, session.get("analysis"));
      details.put("version", JsonUtils.longValue(details.get("version")) + 1);
      sessionsDao.updateSessionAnalysis(sessionId, JsonUtils.write(json, details));
      contextService.deactivateMessage(messageId);
      contextService.invalidateSummaries(sessionId);
      boolean deleted = sessionsDao.deleteEmptyViewerSession(owner, viewer, sessionId) == 1;
      if (deleted) contextService.deactivateSession(sessionId);
      return deleted;
    }));
  }

  // 참여자 범위만 확인한다. 이미 만들어진 본인 대화 요약은 현재 클론 등급으로 다시 가리지 않는다.
  public Map<String, Object> prepareViewerConversationContext(String owner, String viewer, Long sessionId) {
    if (sessionsDao.selectViewerSession(sessionId, owner, viewer) == null)
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    Map<String, Object> result = new LinkedHashMap<>(contextService.prepareConversationContext(sessionId));
    result.put("sessionId", sessionId.toString());
    return result;
  }

  // 답변 저장·삭제는 모두 소유자 행 다음 세션 행 순서로 잠근다.
  Map<String, Object> lockViewerSession(String owner, String viewer, Long sessionId) {
    memberDataService.lockMember(owner);
    Map<String, Object> session = sessionsDao.selectSessionForUpdate(sessionId);
    if (session == null || !owner.equals(session.get("owner_email"))
        || !viewer.equals(session.get("viewer_email")) || !"viewer".equals(session.get("conversation_type")))
      throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    return session;
  }

  // 요청 범위와 현재 상태를 확인하고 작업 또는 대화 세션을 시작한다.
  public Map<String, Object> createViewerSession(String owner, String actor, Long batch) {
    memberDataService.requireMember(owner);
    memberDataService.requireMember(actor);
    if (batch != null) memberDataService.requireOwnerSession(owner, batch);
    Long session = memberDataService.getNextSequenceValue("sessions", "session_id");
    Map<String, Object> details = JsonUtils.object();
    details.put("version", 0);
    if (batch != null) details.put("batchId", batch.toString());
    tx.executeWithoutResult(
        status -> {
          memberDataService.lockMember(owner);
          sessionsDao.insertViewerSession(session, owner, actor, JsonUtils.write(json, details));
        });
    return getCurrentViewerConversationHistory(owner, actor);
  }

  // 선택한 소유자·정보이용자의 현재(최신) 대화 이력을 조회한다. 방금 만든 빈 대화처럼 등급 판단이 필요 없는 경우에 쓴다.
  public Map<String, Object> getCurrentViewerConversationHistory(String owner, String actor) {
    return getCurrentViewerConversationHistory(owner, actor, ConversationAccessService.OWNER_LEVEL);
  }

  // 선택한 소유자·정보이용자의 현재(최신) 대화 이력을 지금 접근 등급 기준으로 조회한다.
  public Map<String, Object> getCurrentViewerConversationHistory(String owner, String actor, int maxAccessLevel) {
    memberDataService.requireMember(owner);
    memberDataService.requireMember(actor);
    return buildViewerConversationHistory(owner, actor, sessionsDao.selectCurrentViewerSession(owner, actor), maxAccessLevel);
  }

  // 지정한 대변인 대화의 이력을 지금 접근 등급 기준으로 조회한다. 본인의 대화가 아니면 빈 결과다.
  public Map<String, Object> getViewerConversationHistory(String owner, String actor, Long sessionId, int maxAccessLevel) {
    memberDataService.requireMember(owner);
    memberDataService.requireMember(actor);
    return buildViewerConversationHistory(owner, actor, sessionsDao.selectViewerSession(sessionId, owner, actor), maxAccessLevel);
  }

  // 대화 이력을 조립한다. 답변 당시 등급이 지금 등급보다 높았던 답변은 내용을 가리고(hidden),
  // 그런 답변이 있는 대화는 이어서 질문할 수 없게(continuable=false) 한다. 이어서 물으면 가린 답변이 대화 문맥으로 다시 쓰이기 때문이다.
  private Map<String, Object> buildViewerConversationHistory(String owner, String actor, Map<String, Object> selected, int maxAccessLevel) {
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
    for (Map<String, Object> turn : sessionMessagesDao.selectAllViewerMessages(owner, actor, session)) {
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
  static boolean answerVisible(Object response, int maxAccessLevel) {
    if (maxAccessLevel >= ConversationAccessService.OWNER_LEVEL) return true;
    Object level = JsonUtils.path(response, "accessLevel");
    return level instanceof Number number && number.intValue() <= maxAccessLevel;
  }

  // 정보이용자의 대변인 대화 목록을 마지막 질문 순으로 조회한다. 권한이 철회된 클론과의 대화와 빈 대화는 뺀다.
  // 저장한 제목이 없으면 첫 질문 앞부분을 쓴다.
  public Map<String, Object> getViewerConversations(String viewer) {
    memberDataService.requireMember(viewer);
    List<Object> items = JsonUtils.array();
    for (Map<String, Object> row : sessionsDao.selectAllViewerSessions(viewer)) {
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
}
