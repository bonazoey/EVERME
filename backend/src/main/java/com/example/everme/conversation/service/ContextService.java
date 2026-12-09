package com.example.everme.conversation.service;

import com.example.everme.member.service.MemberDataService;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.conversation.dao.ContextDao;
import com.example.everme.conversation.dao.MessageDao;
import com.example.everme.conversation.dao.SessionDao;
import com.example.everme.conversation.entity.ContextSummaries;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.prompt.AnalysisPrompts;
import com.example.everme.common.TextValidation;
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
  public Map<String, Object> prepareConversationContext(Long session) {
    Map<String, Object> snapshot = refreshSummariesAndContext(session);
    return tx.execute(status -> {
      requireUnchangedSessionSnapshot(session, snapshot);
      return buildContextInput(session);
    });
  }

  private Map<String, Object> buildContextInput(Long session) {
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
  public void synchronizeConversationContext(Long session) {
    refreshSummariesAndContext(session);
  }

  // 수정 대상과 이후 대화를 제외한 직전 문맥만 준비한다.
  public Map<String, Object> prepareContextBeforeMessage(Long session, Long messageId) {
    refreshSummariesAndContext(session);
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
    contextDao.deleteMessageContext(messageId);
  }

  // 대화방 삭제 시 저장된 모든 문맥을 비활성화한다.
  public void deactivateSession(Long sessionId) {
    contextDao.deleteSessionContext(sessionId);
  }

  // 메시지 삭제 후 파생 요약을 버리고 다음 prepare에서 남은 원문으로 재구성한다.
  public void invalidateSummaries(Long session) {
    contextDao.deleteSessionSummaries(session);
  }

  private Map<String, Object> refreshSummariesAndContext(Long session) {
    Map<String, Object> snapshot = tx.execute(status -> {
      Map<String, Object> selected = sessionDao.selectSessionForUpdate(session);
      if (selected == null) throw new ApiException(404, "대화방을 찾을 수 없습니다.");
      Map<String, Object> copy = new java.util.LinkedHashMap<>(selected);
      copy.put("pairs", messageDao.selectAllSessionPairs(session));
      return copy;
    });
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> pairs = (List<Map<String, Object>>) snapshot.get("pairs");
    int count = pairs.size(), blocks = Math.max(0, (count - 20) / 20);
    // 이전 정책으로 너무 일찍 생성된 요약은 원문 보존 상태에서 다시 구성한다.
    tx.executeWithoutResult(
        status -> {
          requireUnchangedSessionSnapshot(session, snapshot);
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
      List<Object> turns = JsonUtils.childList(request, "turns");
      for (Map<String, Object> pair : selected) {
        turns.add(Map.of("user", pair.get("user_text"), "assistant", pair.get("assistant_text")));
      }
      // 첫 구간이면 첫 발언 전에 AI가 던진 추천 질문을 함께 넘겨 첫 답의 맥락을 요약에 남긴다.
      String openingQuestion = JsonUtils.text(selected.getFirst().get("opening_question"));
      if (segment == 1 && !openingQuestion.isBlank()) {
        request.put("openingQuestion", openingQuestion);
      }
      Ai.Result result =
          ai.structured(
              "summary",
              AnalysisPrompts.CONTEXT_SUMMARY,
              request,
              schemas.object(Map.of("summary", schemas.string())));
      String summary = JsonUtils.text(result.data().get("summary"));
      TextValidation.modelText(summary, 1000, "대화 요약");
      tx.executeWithoutResult(
          status -> {
            String owner = sessionDao.selectSessionOwner(session);
            records.lockMember(owner);
            requireUnchangedSessionSnapshot(session, snapshot);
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
            synchronizeContextWindow(session);

          });
    }
    tx.executeWithoutResult(
        status -> {
          requireUnchangedSessionSnapshot(session, snapshot);
          synchronizeContextWindow(session);
        });
    return snapshot;
  }

  // viewer 삭제·추가가 요약 생성 중 일어나면 동일 건수여도 이전 결과를 저장하지 않는다.
  private void requireUnchangedSessionSnapshot(Long session, Map<String, Object> snapshot) {
    Map<String, Object> current = sessionDao.selectSessionForUpdate(session);
    if (current == null) throw new ApiException(404, "대화방을 찾을 수 없습니다.");
    if ("viewer".equals(snapshot.get("conversation_type"))
        && JsonUtils.longValue(JsonUtils.parseMap(json, current.get("analysis")).get("version"))
            != JsonUtils.longValue(JsonUtils.parseMap(json, snapshot.get("analysis")).get("version")))
      throw ApiException.conflict("요약 중 대화가 변경되었습니다. 다시 시도해 주세요.");
  }

  private void synchronizeContextWindow(Long session) {
    contextDao.insertContextMessages(session);
    contextDao.updateContextWindow(session);
    contextDao.deleteSummarizedContext(session);
  }
}
