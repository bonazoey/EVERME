package com.example.everme.service;

import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.LinkedHashMap;
import com.example.everme.common.JsonUtils;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import com.example.everme.ai.Ai;
import com.example.everme.common.Vectors;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.exception.ApiException;
import com.example.everme.support.MessageWriter;

// 장기기억 보관과 소유자·정보이용자 범위별 벡터 검색을 담당한다.
@Service
public class MemoryService {
  // 메타데이터 access_level(1~4)은 추출 단계에서 AI가 매긴 자료 등급이다. 등급이 없는 자료는 L4 이용자에게만 보인다.
  private static final String ACCESS_LEVEL_KEY = "access_level";
  private static final int OWNER_SEARCH_CANDIDATES = 20;
  private static final int OWNER_RELATED_LIMIT = 15;
  private final PgVectorStore context;
  private final PgVectorStore memory;
  private final SessionDao sessionDao;
  private final MessageDao messageDao;
  private final MemoryDao memoryDao;
  private final Ai ai;

  public MemoryService(@Qualifier("sessionMessageStore") PgVectorStore context, @Qualifier("memoryStore") PgVectorStore memory, SessionDao sessionDao, MessageDao messageDao, MemoryDao memoryDao, Ai ai) {
    this.context = context;
    this.memory = memory;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.memoryDao = memoryDao;
    this.ai = ai;
  }

  // 소유자의 최신 100쌍 범위에서 관련 원문을 벡터 검색한다.
  public List<Document> context(String owner, Long session, String question) {
    return context(owner, session, question, ConversationAccessService.OWNER_LEVEL);
  }

  // 정보이용자 접근 등급 이하로 분류된 소유자 최신 100쌍 원문만 벡터 검색한다.
  public List<Document> context(String owner, Long session, String question, int maxAccessLevel) {
    return context(owner, session, question, maxAccessLevel, 8, null);
  }

  private List<Document> context(String owner, Long session, String question, int maxAccessLevel,
      int topK, Long excludedSession) {
    // 보관 원문은 이력에 남기되 최근 100쌍만 벡터 검색 대상으로 제한한다.
    List<Object> candidates =
        messageDao.selectAllRecentOwnerMessages(owner).stream()
            .map(row -> (Object) Long.valueOf(row.get("id").toString()).toString())
            .toList();
    if (candidates.isEmpty()) return List.of();
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    var filter = builder.and(scope(owner, owner, "owner"), builder.in("message_id", candidates));
    if (session != null) filter = builder.and(filter, builder.eq("session_id", session.toString()));
    if (excludedSession != null)
      filter = builder.and(filter, builder.ne("session_id", excludedSession.toString()));
    filter = withAccessLevel(filter, maxAccessLevel);
    return context.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(topK)
            .similarityThreshold(0.35)
            .filterExpression(filter.build())
            .build());
  }

  // 정보이용자와 현재 세션의 범위를 확인하고 본인 대화 이력을 검색한다.
  public List<Document> viewerHistory(String owner, String viewer, Long session, String question) {
    Map<String, Object> selected = sessionDao.selectSessionParticipants(session);
    if (selected == null
        || !owner.equals((String) selected.get("owner_email"))
        || !viewer.equals((String) selected.get("viewer_email"))
        || !"viewer".equals(selected.get("conversation_type").toString())) {
      throw ApiException.invalid("정보이용자 대화방 접근 범위가 올바르지 않습니다.");
    }
    return context.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(8)
            .similarityThreshold(0.35)
            .filterExpression(
                new FilterExpressionBuilder().and(scope(owner, viewer, "viewer"),
                    new FilterExpressionBuilder().eq("session_id", session.toString())).build())
            .build());
  }

  // 선택한 소유자의 장기기억만 벡터 검색한다.
  public List<Document> memories(String owner, String question, int maxAccessLevel) {
    List<Object> activeIds = new java.util.ArrayList<>();
    for (String id : memoryDao.selectActiveArchivedMessageIds(owner)) activeIds.add(id);
    if (activeIds.isEmpty()) return List.of();
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    return memory.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(8)
            .similarityThreshold(0.35)
            .filterExpression(withAccessLevel(builder.and(scope(owner, owner, "owner"), builder.in("message_id", activeIds)), maxAccessLevel).build())
            .build());
  }

  // 삭제되지 않은 본인 대화의 사용자 발언만 답변의 참고 자료로 제공한다.
  public List<String> ownerRelated(String owner, Long currentSession, String question) {
    List<Document> found = new java.util.ArrayList<>(context(owner, null, question,
        ConversationAccessService.OWNER_LEVEL, OWNER_SEARCH_CANDIDATES, currentSession));
    List<Object> archivedIds = memoryDao.selectActiveArchivedMessageIds(owner).stream()
        .map(id -> (Object) id).toList();
    if (!archivedIds.isEmpty()) {
      FilterExpressionBuilder builder = new FilterExpressionBuilder();
      var filter = builder.and(scope(owner, owner, "owner"), builder.in("message_id", archivedIds));
      if (currentSession != null)
        filter = builder.and(filter, builder.ne("session_id", currentSession.toString()));
      found.addAll(memory.similaritySearch(SearchRequest.builder().query(question).topK(OWNER_SEARCH_CANDIDATES)
          .similarityThreshold(0.35)
          .filterExpression(filter.build()).build()));
    }
    Map<String, Document> selected = new LinkedHashMap<>();
    found.stream()
        .filter(doc -> currentSession == null || !currentSession.toString().equals(
            String.valueOf(doc.getMetadata().get("session_id"))))
        // 두 저장소의 유사도 점수를 합쳐 정렬하고, 중복 발언은 높은 점수를 우선한다.
        .sorted(Comparator.comparing(Document::getScore,
            Comparator.nullsLast(Comparator.reverseOrder())))
        .filter(doc -> !JsonUtils.text(doc.getMetadata().get("user_text")).isBlank())
        .forEach(doc -> selected.putIfAbsent(JsonUtils.text(doc.getMetadata().get("user_text")), doc));
    List<Document> anchors = selected.values().stream().limit(OWNER_RELATED_LIMIT).toList();
    List<Long> ids = anchors.stream().map(doc -> JsonUtils.text(doc.getMetadata().get("message_id")))
        .filter(id -> id.matches("[0-9]{1,18}")).map(Long::valueOf).distinct().toList();
    Map<String, List<String>> blocks = new LinkedHashMap<>();
    if (!ids.isEmpty()) {
      for (Map<String, Object> row : messageDao.selectAllOwnerSearchContexts(owner, ids, currentSession)) {
        String anchorId = row.get("anchor_id").toString();
        String turn = "[sessionId=" + row.get("session_id") + ", messageId=" + row.get("id") + "]\n"
            + "USER (" + JsonUtils.text(row.get("user_received_at")) + "): " + JsonUtils.text(row.get("user_text"))
            + "\nASSISTANT (" + JsonUtils.text(row.get("assistant_received_at")) + "): " + JsonUtils.text(row.get("assistant_text"));
        blocks.computeIfAbsent(anchorId, key -> new java.util.ArrayList<>()).add(turn);
      }
    }
    return anchors.stream().map(doc -> {
      List<String> turns = blocks.get(JsonUtils.text(doc.getMetadata().get("message_id")));
      return turns == null ? JsonUtils.text(doc.getMetadata().get("user_text")) : String.join("\n\n", turns);
    }).toList();
  }

  // L4 미만이면 access_level이 허용 등급 이하인 자료만 남긴다. 등급이 없는 자료는 조건을 만족하지 않아 제외된다.
  private FilterExpressionBuilder.Op withAccessLevel(FilterExpressionBuilder.Op filter, int maxAccessLevel) {
    if (maxAccessLevel >= ConversationAccessService.OWNER_LEVEL) return filter;
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    return builder.and(filter, builder.lte(ACCESS_LEVEL_KEY, maxAccessLevel));
  }

  private FilterExpressionBuilder.Op scope(String owner, String actor, String type) {
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    return builder.and(builder.eq("owner_email", owner),
        builder.and(builder.eq("viewer_email", actor), builder.eq("conversation_type", type)));
  }

  // 저장과 임베딩이 완료된 오래된 소유자 원문을 장기기억으로 보관한다.
  public void retain(String owner, String actor, String type) {
    if (!"owner".equals(type)) return;
    for (Map<String, Object> row : memoryDao.selectAllOverflowMessages(owner)) {
      Long id = ((Number) row.get("id")).longValue();
      if (!memoryDao.selectArchiveReady(id)) continue;
      memoryDao.insertArchivedMemory(id);
      messageDao.updateMessageStatus(id, "archived");
    }
  }

  // 정보이용자 이력에서 검색 전에 누락된 임베딩을 보완한다.
  public void prepareViewerHistory(String owner, String viewer, Long session) {
    while (true) {
      List<Map<String, Object>> missing = messageDao.selectAllViewerMessagesWithoutEmbedding(owner, viewer, session);
      if (missing.isEmpty()) {
        return;
      }
      List<float[]> vectors = embedViewerHistory(missing);
      for (int i = 0; i < missing.size(); i++) {
        messageDao.updateMessageEmbedding(
                ((Number) missing.get(i).get("id")).longValue(), Vectors.format(vectors.get(i)));
      }
    }
  }

  private List<float[]> embedViewerHistory(List<Map<String, Object>> pairs) {
    return ai.embed(
        pairs.stream()
            .map(
                pair -> MessageWriter.content(
                    pair.get("user_text").toString(), pair.get("assistant_text").toString()))
            .toList());
  }

}
