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

import com.example.everme.common.JsonUtils;
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.conversation.dto.QueryResponse;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.exception.ApiException;
import com.example.everme.member.service.MemberDataService;
import com.fasterxml.jackson.databind.ObjectMapper;

// 소유자 대화방의 목록·상세 조회, 제목 변경, 생성·비활성화, 내보내기를 관리한다. 답변 생성 흐름은 OwnerConversationService가 맡는다.
@Service
public class OwnerSessionService {
  // 상수
  private static final Logger log = LoggerFactory.getLogger(OwnerSessionService.class);

  // 필드
  private final SessionsDao sessionsDao;
  private final SessionMessagesDao sessionMessagesDao;
  private final MemoryDao memoryDao;
  private final MemberDataService memberDataService;
  private final ContextService contextService;
  private final ObjectMapper json;
  private final TransactionTemplate tx;

  // 생성자
  public OwnerSessionService(SessionsDao sessionsDao, SessionMessagesDao sessionMessagesDao, MemoryDao memoryDao,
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
  public List<QueryResponse.Session> getConversations(String user) {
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

  // 회원의 대화방·메시지·기억을 내려받을 JSON 구조로 모은다.
  @Transactional(readOnly = true)
  public Map<String, Object> exportConversations(String email) {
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
  String openingQuestion(Map<String, Object> message) {
    Map<String, Object> metadata = JsonUtils.parseMap(json, message.get("metadata"));
    return JsonUtils.text(JsonUtils.path(metadata, "response", "openingQuestion"));
  }

  // 첫 발언(추천 질문으로 시작했으면 그 질문)의 앞 30자로 임시 제목을 만든다. 짧은 답보다 질문이 대화를 잘 나타낸다.
  static String provisionalTopic(String firstUserText, String openingQuestion) {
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
}
