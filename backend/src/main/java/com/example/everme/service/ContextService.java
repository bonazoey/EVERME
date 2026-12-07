package com.example.everme.service;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.dao.ContextDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.entity.ContextSummaries;
import com.example.everme.exception.ApiException;
import com.example.everme.prompt.AnalysisPrompts;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 최근 20쌍 문맥을 JDBC에 보존하고 20쌍 단위 요약을 최근 5개로 제한한다. */
@Service
public class ContextService {
  // 필드
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final ContextDao contextDao;
  private final MemberDataService records;
  private final ChatMemory memory;
  private final Ai ai;
  private final AiSchemas schemas;
  private final ObjectMapper json;
  private final TransactionTemplate tx;

  // 생성자
  public ContextService(
      SessionDao sessionDao, MessageDao messageDao, ContextDao contextDao,
      MemberDataService records,
      ChatMemory memory,
      Ai ai,
      AiSchemas schemas,
      ObjectMapper json,
      TransactionTemplate tx) {
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.contextDao = contextDao;
    this.records = records;
    this.memory = memory;
    this.ai = ai;
    this.schemas = schemas;
    this.json = json;
    this.tx = tx;
  }

  // 다음 질문 전 완료 블록을 요약하고 최근 문맥을 읽는 메소드
  public Map<String, Object> prepare(Long session) {
    refresh(session);
    Map<String, Object> input = JsonUtils.object();
    List<Object> summaries = JsonUtils.childList(input, "summaries");
    for (ContextSummaries summary : contextDao.selectAllContextSummaries(session)) {
      Map<String, Object> item = JsonUtils.object();
      item.put("id", "summary:" + summary.getId());
      item.put("sessionId", session.toString());
      item.put("startMessageId", summary.getStartMessageId().toString());
      item.put("endMessageId", summary.getEndMessageId().toString());
      item.put("segment", summary.getSegmentNo());
      item.put("summary", summary.getContent());
      summaries.add(item);
    }
    List<Object> recent = JsonUtils.childList(input, "recent");
    List<Message> messages = memory.get(session.toString());
    List<Map<String, Object>> pairs = messageDao.selectAllSessionPairs(session);
    int first = pairs.size() - messages.size() / 2;
    // 최근 문맥이 첫 쌍부터 시작하면 첫 발언 전에 AI가 던진 추천 질문을 앞에 붙인다.
    if (first == 0 && !messages.isEmpty()) {
      String openingQuestion = JsonUtils.text(pairs.getFirst().get("opening_question"));
      if (!openingQuestion.isBlank()) {
        Object pairId = pairs.getFirst().get("id");
        Map<String, Object> item = JsonUtils.object();
        item.put("id", "context:" + pairId + ":opening");
        item.put("messageId", pairId.toString());
        item.put("sessionId", session.toString());
        item.put("role", "assistant");
        item.put("content", openingQuestion);
        recent.add(item);
      }
    }
    for (int index = 0; index < messages.size(); index++) {
      Message message = messages.get(index);
      Object pairId = pairs.get(first + index / 2).get("id");
      Map<String, Object> item = JsonUtils.object();
      item.put("id", "context:" + pairId + ":" + message.getMessageType().getValue());
      item.put("messageId", pairId.toString());
      item.put("sessionId", session.toString());
      item.put("role", message.getMessageType().getValue());
      item.put("content", message.getText());
      recent.add(item);
    }
    return input;
  }

  // 저장 원문으로 JDBC 문맥을 동기화하는 메소드
  public void recorded(Long session) {
    refresh(session);
  }

  // 수정 대상과 이후 대화를 제외한 직전 문맥만 준비한다.
  public Map<String, Object> prepareBefore(Long session, Long messageId) {
    refresh(session);
    List<Map<String, Object>> pairs = messageDao.selectAllSessionPairs(session);
    int end = -1;
    for (int i = 0; i < pairs.size(); i++) {
      if (messageId.equals(((Number) pairs.get(i).get("id")).longValue())) { end = i; break; }
    }
    if (end < 0) throw new ApiException(404, "메시지를 찾을 수 없습니다.");
    int start = Math.max(0, end - 20);
    Map<String, Object> input = JsonUtils.object();
    List<Object> summaries = JsonUtils.childList(input, "summaries");
    for (ContextSummaries summary : contextDao.selectAllContextSummaries(session)) {
      long firstId = summary.getStartMessageId();
      long lastId = summary.getEndMessageId();
      if (firstId <= messageId && messageId <= lastId)
        throw ApiException.conflict("이미 요약된 발언은 정정할 수 없습니다.");
      if (start > 0 && lastId < ((Number) pairs.get(start).get("id")).longValue())
        summaries.add(Map.of("summary", summary.getContent()));
    }
    List<Object> recent = JsonUtils.childList(input, "recent");
    String openingQuestion = JsonUtils.text(pairs.getFirst().get("opening_question"));
    if (start == 0 && !openingQuestion.isBlank()) {
      recent.add(Map.of("role", "assistant", "content", openingQuestion));
    }
    for (int i = start; i < end; i++) {
      Map<String, Object> pair = pairs.get(i);
      recent.add(Map.of("role", "user", "content", pair.get("user_text")));
      recent.add(Map.of("role", "assistant", "content", pair.get("assistant_text")));
    }
    return input;
  }

  public void correctMessage(Long messageId, String content, String assistant) {
    contextDao.updateOwnerMessageContext(messageId, content, assistant);
  }

  public void deactivateMessage(Long messageId) {
    contextDao.deactivateMessageContext(messageId);
  }

  // 대화방 삭제 시 저장된 모든 문맥을 비활성화한다.
  public void deactivateSession(Long sessionId) {
    contextDao.deactivateSessionContext(sessionId);
  }

  private void refresh(Long session) {
    List<Map<String, Object>> pairs = messageDao.selectAllSessionPairs(session);
    int count = pairs.size(), blocks = Math.max(0, (count - 20) / 20);
    // 이전 정책으로 너무 일찍 생성된 요약은 원문 보존 상태에서 다시 구성한다.
    tx.executeWithoutResult(
        status -> {
          sessionDao.selectSessionForUpdate(session);
          int eligible = Math.max(0, (messageDao.selectAllSessionPairs(session).size() - 20) / 20);
          contextDao.deletePrematureSummaries(session, eligible);
        });
    List<ContextSummaries> summaries = contextDao.selectAllContextSummaries(session);
    int latest =
        summaries.isEmpty() ? 0 : summaries.getLast().getSegmentNo();
    for (int segment = latest + 1; segment <= blocks; segment++) {
      int number = segment;
      List<Map<String, Object>> selected = pairs.subList((segment - 1) * 20, segment * 20);
      Map<String, Object> request = JsonUtils.object();
      request.put(
          "turns",
          JsonUtils.convert(
              json,
              selected.stream()
                  .map(
                      p -> Map.of("user", p.get("user_text"), "assistant", p.get("assistant_text")))
                  .toList()));
      Ai.Result result =
          ai.structured(
              "summary",
              AnalysisPrompts.CONTEXT_SUMMARY,
              request,
              schemas.object(Map.of("summary", schemas.string())));
      String summary = JsonUtils.text(result.data().get("summary"));
      Validation.text(summary, 1000, "대화 요약");
      tx.executeWithoutResult(
          status -> {
            String owner = sessionDao.selectSessionOwner(session);
            Map<String, Object> user = records.lockMember(owner);
            sessionDao.selectSessionForUpdate(session);
            if (messageDao.selectAllSessionPairs(session).size() != count)
              throw ApiException.conflict("요약 중 대화가 변경되었습니다. 다시 시도해 주세요.");
            List<ContextSummaries> now = contextDao.selectAllContextSummaries(session);
            int high = now.isEmpty() ? 0 : now.getLast().getSegmentNo();
            if (high >= number) return;
            contextDao.insertContextSummary(
                    session,
                    number,
                    ((Number) selected.getFirst().get("id")).longValue(),
                    ((Number) selected.getLast().get("id")).longValue(),
                    summary);
            contextDao.deleteOldContextSummaries(session);
            write(session);

          });
    }
    tx.executeWithoutResult(
        status -> {
          sessionDao.selectSessionForUpdate(session);
          write(session);
        });
  }

  private void write(Long session) {
    contextDao.insertContextMessages(session);
    contextDao.updateContextWindow(session);
    contextDao.deleteSummarizedContext(session);
  }
}
