package com.example.everme.conversation.support;

import java.util.List;

import com.example.everme.common.JsonUtils;
import com.example.everme.common.Vectors;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.exception.ApiException;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

// 사용자·정보이용자 원문의 공통 저장 형식을 구성하는 내부 협력 객체다.
@Component
public class MessageWriter {
  private final SessionsDao sessionDao;
  private final SessionMessagesDao messageDao;
  private final ObjectMapper json;

  public MessageWriter(SessionsDao sessionDao, SessionMessagesDao messageDao, ObjectMapper json) {
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.json = json;
  }

  public static String formatConversationContent(String user, String assistant) {
    return "USER: " + user + "\nASSISTANT: " + assistant;
  }

  // 첫 발언 전에 AI가 던진 추천 질문이 있으면 ASSISTANT → USER → ASSISTANT 순서로 원문을 구성한다.
  public static String formatConversationContent(String openingQuestion, String user, String assistant) {
    if (openingQuestion == null || openingQuestion.isBlank()) return formatConversationContent(user, assistant);
    return "ASSISTANT: " + openingQuestion + "\n" + formatConversationContent(user, assistant);
  }

  public Map<String, Object> buildMessageMetadata(String owner, String actor, Long session, String type) {
    Map<String, Object> meta = JsonUtils.object();
    meta.put("owner_email", owner.toString());
    meta.put("viewer_email", actor.toString());
    meta.put("session_id", session.toString());
    meta.put("conversation_type", type);
    return meta;
  }

  // 세션 참여자와 종류를 확인하고 수신 시각·원문·임베딩을 기록한다.
  public void insertConversationPair(
      Long id,
      String owner,
      String actor,
      Long session,
      String type,
      int ordinal,
      String user,
      String assistant,
      float[] vector,
      Instant received,
      Instant answered,
      boolean synthetic,
      Object response) {
    insertConversationPair(id, owner, actor, session, type, ordinal, user, assistant, vector, received, answered, synthetic, response, Map.of());
  }

  // 공개 등급을 원문과 같은 INSERT에 저장한다. 미판정 신규 자료는 L4로 제한한다.
  public void insertConversationPair(Long id, String owner, String actor, Long session, String type, int ordinal, String user, String assistant, float[] vector, Instant received, Instant answered, boolean synthetic, Object response, Map<String, Object> classification) {
    Map<String, Object> selected = sessionDao.selectSessionForUpdate(session);
    if (selected == null
        || !owner.equals((String) selected.get("owner_email"))
        || !actor.equals((String) selected.get("viewer_email"))
        || !type.equals(selected.get("conversation_type").toString())) {
      throw ApiException.conflict("대화방의 소유자·참여자·종류가 일치하지 않습니다.");
    }
    Map<String, Object> meta = buildMessageMetadata(owner, actor, session, type);
    meta.put("message_id", id.toString());
    meta.put("ordinal", ordinal);
    meta.put("user_text", user);
    meta.put("assistant_text", assistant);
    meta.put("user_received_at", received.toString());
    meta.put("assistant_received_at", answered.toString());
    meta.put("synthetic", synthetic);
    if (vector != null) meta.put("knowledge_raw_version", 1);
    if (classification != null && !classification.isEmpty()) {
      String level = JsonUtils.text(classification.get("level"));
      if (!List.of("L1", "L2", "L3", "L4").contains(level)) throw ApiException.badGateway("공개 등급을 확인해 주세요.");
      meta.put("classification", classification);
      meta.put("access_level", Integer.parseInt(level.substring(1)));
    } else {
      meta.put("access_level", 4);
      meta.put("classification", Map.of("level", "L4", "reason", "등급 미판정 자료", "source", "unclassified"));
    }
    if (synthetic) {
      meta.put("time_semantics", "generation_request_response_shared_by_pairs");
    }
    if (response != null) {
      meta.put("response", response);
    }
    messageDao.insertSessionMessage(
            id,
            formatConversationContent(JsonUtils.text(JsonUtils.path(response, "openingQuestion")), user, assistant),
            vector == null ? null : Vectors.format(vector),
            JsonUtils.write(json, meta),
            "owner".equals(type) ? "pending" : "saved");
  }
}
