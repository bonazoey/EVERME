package com.example.everme.conversation.service;

import com.example.everme.conversation.support.CloneTools;

import com.example.everme.common.TextValidation;

import com.example.everme.access.service.ConversationAccessService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.time.Instant;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.everme.common.JsonUtils;
import com.example.everme.ai.AiSchemas;
import com.example.everme.conversation.dao.ConversationSearchDao;
import com.example.everme.conversation.entity.ConversationSearchDocuments;
import com.example.everme.conversation.prompt.KnowledgePrompts;
import org.slf4j.LoggerFactory;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import com.example.everme.conversation.dao.EvidenceDao;
import java.util.List;
import java.util.Map;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import com.example.everme.ai.Ai;
import com.example.everme.common.Vectors;
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.exception.ApiException;
import com.example.everme.conversation.support.MessageWriter;
import com.example.everme.conversation.support.KnowledgeToolSession;
import com.example.everme.member.service.MemberDataService;
import com.example.everme.member.support.MemberInformation;

// 장기기억 보관과 소유자·정보이용자 범위별 벡터 검색을 담당한다.
@Service
public class ConversationKnowledgeService {
  // 메타데이터 access_level(1~4)은 추출 단계에서 AI가 매긴 자료 등급이다. 등급이 없는 자료는 L4 이용자에게만 보인다.
  private static final String ACCESS_LEVEL_KEY = "access_level";
  private final PgVectorStore context;
  private final PgVectorStore memory;
  private final SessionsDao sessionDao;
  private final SessionMessagesDao messageDao;
  private final MemoryDao memoryDao;
  private final Ai ai;
  private final EvidenceDao evidenceDao;
  private final MemberDataService members;
  private static final int MAX_KEYWORDS = 5, MIN_KEYWORD_LENGTH = 2, MAX_KEYWORD_LENGTH = 20;
  private final ConversationSearchDao knowledge;
  private final ObjectMapper json;
  private final AiSchemas schemas;
  private final TransactionTemplate tx;
  private final ConversationAccessService access;
  @Value("${knowledge.search.enabled:true}")
  private boolean searchEnabled;
  @Value("${knowledge.index.enabled:true}")
  private boolean indexEnabled;
  private final Set<Long> running = ConcurrentHashMap.newKeySet();
  private final ExecutorService indexing = Executors.newFixedThreadPool(4, task -> {
    Thread thread = new Thread(task, "conversation-knowledge");
    thread.setDaemon(true);
    return thread;
  });

  public ConversationKnowledgeService(@Qualifier("sessionMessageStore") PgVectorStore context,
      @Qualifier("memoryStore") PgVectorStore memory, SessionsDao sessionDao, SessionMessagesDao messageDao, MemoryDao memoryDao,
      Ai ai, ConversationSearchDao knowledge, ObjectMapper json, AiSchemas schemas, TransactionTemplate tx,
      ConversationAccessService access, EvidenceDao evidenceDao, MemberDataService members) {
    this.context = context;
    this.memory = memory;
    this.sessionDao = sessionDao;
    this.messageDao = messageDao;
    this.memoryDao = memoryDao;
    this.ai = ai;
    this.evidenceDao = evidenceDao;
    this.members = members;
    this.knowledge = knowledge;
    this.json = json;
    this.schemas = schemas;
    this.tx = tx;
    this.access = access;
  }

  // 소유자의 최신 100쌍 범위에서 관련 원문을 벡터 검색한다.
  public List<Document> searchOwnerMessages(String owner, Long session, String question) {
    return searchOwnerMessages(owner, session, question, ConversationAccessService.OWNER_LEVEL);
  }

  // 정보이용자 접근 등급 이하로 분류된 소유자 최신 100쌍 원문만 벡터 검색한다.
  public List<Document> searchOwnerMessages(String owner, Long session, String question, int maxAccessLevel) {
    return searchOwnerMessages(owner, session, question, maxAccessLevel, true);
  }

  // 고정 검색 범위가 ALL이면 최신 100쌍 ID 제한 없이 활성 소유자 원문을 검색한다.
  public List<Document> searchOwnerMessages(String owner, Long session, String question, int maxAccessLevel, boolean recent) {
    // 보관 원문은 이력에 남기되 최근 100쌍만 벡터 검색 대상으로 제한한다.
    List<Object> candidates = new ArrayList<>();
    if (recent) for (Map<String, Object> row : messageDao.selectAllRecentOwnerMessages(owner))
      candidates.add(String.valueOf(row.get("id")));
    if (!recent) for (Long id : messageDao.selectAllOwnerSearchMessageIds(owner)) candidates.add(id.toString());
    if (candidates.isEmpty())
      return List.of();
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    FilterExpressionBuilder.Op filter = builder.and(scope(owner, owner, "owner"), builder.in("message_id", candidates));
    if (session != null) filter = builder.and(filter, builder.eq("session_id", session.toString()));
    filter = withAccessLevel(filter, maxAccessLevel);
    return context.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(8)
            .similarityThreshold(0.35)
            .filterExpression(filter.build())
            .build());
  }

  // 정보이용자와 현재 세션의 범위를 확인하고 본인 대화 이력을 검색한다.
  public List<Document> searchViewerHistory(String owner, String viewer, Long session, String question) {
    Map<String, Object> selected = sessionDao.selectSessionParticipants(session);
    if (selected == null
        || !owner.equals((String) selected.get("owner_email"))
        || !viewer.equals((String) selected.get("viewer_email"))
        || !"viewer".equals(selected.get("conversation_type").toString())) {
      throw ApiException.badGateway("정보이용자 대화방 접근 범위가 올바르지 않습니다.");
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
  public List<Document> searchArchivedMemories(String owner, String question, int maxAccessLevel) {
    return searchArchivedMemories(owner, question, maxAccessLevel, 8);
  }

  // 페이지 조회용 후보를 한 번에 확보해 요청 내 정렬과 중복을 안정적으로 유지한다.
  private List<Document> searchArchivedMemories(String owner, String question, int maxAccessLevel, int limit) {
    List<Object> activeIds = new java.util.ArrayList<>();
    for (String id : memoryDao.selectAllActiveArchivedMessageIds(owner))
      activeIds.add(id);
    if (activeIds.isEmpty())
      return List.of();
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    List<Document> candidates = new ArrayList<>(memory.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(limit)
            .similarityThreshold(0.35)
            .filterExpression(withAccessLevel(
                builder.and(scope(owner, owner, "owner"), builder.in("message_id", activeIds)), maxAccessLevel).build())
            .build()));
    sortArchivedCandidates(candidates);
    return candidates;
  }

  // 문맥 확장 전 동점 후보의 순서를 고정하고 점수가 없는 자료는 마지막에 둔다.
  private static void sortArchivedCandidates(List<Document> candidates) {
    candidates.sort((left, right) -> {
      Double leftScore = left.getScore(), rightScore = right.getScore();
      int scoreOrder = leftScore == null ? (rightScore == null ? 0 : 1)
          : rightScore == null ? -1 : Double.compare(rightScore, leftScore);
      if (scoreOrder != 0) return scoreOrder;
      return Long.compare(Long.parseLong(left.getId()), Long.parseLong(right.getId()));
    });
  }

  // 삭제되지 않은 본인 대화의 사용자 발언만 답변의 참고 자료로 제공한다.
  public List<String> searchRelatedOwnerMessages(String owner, Long currentSession, String question) {
    return searchRelatedOwnerMessages(owner, currentSession, question, false);
  }

  // 소유자 답변의 기존 검색 경로도 서버가 정한 범위만 사용한다.
  public List<String> searchRelatedOwnerMessages(String owner, Long currentSession, String question, boolean recent) {
    List<Document> found = new java.util.ArrayList<>(searchOwnerMessages(owner, null, question, 4, recent));
    List<Object> archivedIds = new ArrayList<>();
    archivedIds.addAll(memoryDao.selectAllActiveArchivedMessageIds(owner));
    if (!recent && !archivedIds.isEmpty()) {
      FilterExpressionBuilder builder = new FilterExpressionBuilder();
      found.addAll(memory.similaritySearch(SearchRequest.builder().query(question).topK(8)
          .similarityThreshold(0.35)
          .filterExpression(builder.and(scope(owner, owner, "owner"),
              builder.in("message_id", archivedIds)).build())
          .build()));
    }
    Set<String> statements = new LinkedHashSet<>();
    for (Document document : found) {
      if (currentSession != null
          && currentSession.toString().equals(String.valueOf(document.getMetadata().get("session_id"))))
        continue;
      if (document.getMetadata().get("user_text") instanceof String text && !text.isBlank())
        statements.add(text);
      if (statements.size() >= 8)
        break;
    }
    return new ArrayList<>(statements);
  }

  // L4 미만이면 access_level이 허용 등급 이하인 자료만 남긴다. 등급이 없는 자료는 조건을 만족하지 않아 제외된다.
  private FilterExpressionBuilder.Op withAccessLevel(FilterExpressionBuilder.Op filter, int maxAccessLevel) {
    if (maxAccessLevel >= ConversationAccessService.OWNER_LEVEL)
      return filter;
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    return builder.and(filter, builder.lte(ACCESS_LEVEL_KEY, maxAccessLevel));
  }

  private FilterExpressionBuilder.Op scope(String owner, String actor, String type) {
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    // 소유자 기록에는 viewer_email이 없다. 본인 정보이용자 이력에만 참여자 조건을 적용한다.
    if ("owner".equals(type))
      return builder.and(builder.eq("owner_email", owner), builder.eq("conversation_type", type));
    return builder.and(builder.eq("owner_email", owner),
        builder.and(builder.eq("viewer_email", actor), builder.eq("conversation_type", type)));
  }

  // 정보이용자 이력에서 검색 전에 누락된 임베딩을 보완한다.
  public void backfillViewerHistoryEmbeddings(String owner, String viewer, Long session) {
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

  public boolean isKnowledgeSearchAvailable() {
    return searchEnabled && knowledge.selectSearchSchemaReady();
  }

  // DB의 미완료 체크포인트를 복구하며 세션별 중복 실행과 실행기 대기를 제한한다.
  @Scheduled(fixedDelay = 5000)
  public void indexPending() {
    if (!indexEnabled || !knowledge.selectSearchSchemaReady())
      return;
    for (Long sessionId : knowledge.selectAllPendingSessions(1, 32)) {
      if (running.size() >= 4)
        break;
      if (!running.add(sessionId))
        continue;
      indexing.submit(() -> {
        try {
          indexConversation(sessionId);
        } catch (RuntimeException failure) {
          LoggerFactory.getLogger(getClass()).error("knowledge_index_failed sessionId={}", sessionId, failure);
          tx.executeWithoutResult(status -> {
            Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
            if (current == null)
              return;
            Map<String, Object> state = JsonUtils.parseMap(json, current.get("knowledge_state"));
            state.put("dirty", true);
            state.put("retryAt", Instant.now().plusSeconds(60).toString());
            knowledge.updateState(sessionId, JsonUtils.write(json, state));
          });
        } finally {
          running.remove(sessionId);
        }
      });
    }
  }

  // 재실행 가능한 원문 재임베딩·문맥 인덱싱. LLM 호출 중 DB 잠금을 유지하지 않는다.
  public void indexConversation(Long sessionId) {
    String lease = java.util.UUID.randomUUID().toString();
    boolean acquired = Boolean.TRUE.equals(tx.execute(status -> {
      Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
      if (current == null || !Boolean.TRUE.equals(current.get("is_active")))
        return false;
      Map<String, Object> state = JsonUtils.parseMap(json, current.get("knowledge_state"));
      String until = JsonUtils.text(state.get("leaseUntil"));
      if (!until.isEmpty() && Instant.parse(until).isAfter(Instant.now()))
        return false;
      state.put("lease", lease);
      state.put("leaseUntil", Instant.now().plusSeconds(300).toString());
      knowledge.updateState(sessionId, JsonUtils.write(json, state));
      return true;
    }));
    if (!acquired)
      return;
    try {
      indexSession(sessionId);
    } finally {
      tx.executeWithoutResult(status -> {
        Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
        if (current == null)
          return;
        Map<String, Object> state = JsonUtils.parseMap(json, current.get("knowledge_state"));
        if (lease.equals(state.get("lease"))) {
          state.remove("lease");
          state.remove("leaseUntil");
          knowledge.updateState(sessionId, JsonUtils.write(json, state));
        }
      });
    }
  }

  private void indexSession(Long sessionId) {
    Map<String, Object> selected = knowledge.selectSession(sessionId);
    if (selected == null || !Boolean.TRUE.equals(selected.get("is_active")))
      return;
    Map<String, Object> state = JsonUtils.parseMap(json, selected.get("knowledge_state"));
    long revision = JsonUtils.longValue(state.get("revision"));
    List<Map<String, Object>> pairs = knowledge.selectAllIndexPairs(sessionId);
    if (pairs.size() > 1 && JsonUtils.longValue(state.get("version")) != 1) {
      indexHistory(sessionId, revision, pairs);
      return;
    }
    boolean rebuild = JsonUtils.bool(state.get("rebuild")) || JsonUtils.longValue(state.get("version")) != 1;
    long through = rebuild ? 0 : JsonUtils.longValue(state.get("through"));
    if (rebuild)
      tx.executeWithoutResult(status -> knowledge.updateDocumentsStale(sessionId));
    Map<String, Object> latest = rebuild ? null : knowledge.selectLatestDocument(sessionId);
    List<Map<String, Object>> body = new ArrayList<>();
    int segment = latest == null ? 0 : ((Number) latest.get("segment_no")).intValue();
    if (latest != null) {
      Set<String> bodyIds = new HashSet<>();
      for (Object source : JsonUtils
          .list(JsonUtils.parseMap(json, "{\"sources\":" + latest.get("source_json") + "}").get("sources"))) {
        if ("USER_ASSERTION".equals(JsonUtils.text(JsonUtils.path(source, "role"))))
          bodyIds.add(JsonUtils.text(JsonUtils.path(source, "message_id")));
      }
      for (Map<String, Object> pair : pairs)
        if (bodyIds.contains(String.valueOf(pair.get("id"))))
          body.add(pair);
    }
    int firstPending = 0;
    if (through != 0) {
      for (int i = 0; i < pairs.size(); i++)
        if (((Number) pairs.get(i).get("id")).longValue() == through) {
          firstPending = i + 1;
          break;
        }
    }
    for (int position = firstPending; position < pairs.size(); position++) {
      Map<String, Object> next = pairs.get(position);
      long id = ((Number) next.get("id")).longValue();
      List<Map<String, Object>> previous = new ArrayList<>(
          pairs.subList(Math.max(0, position - body.size() - 3), Math.max(0, position - body.size())));
      Map<String, Object> input = JsonUtils.object();
      input.put("body", body);
      input.put("next", next);
      input.put("previous", previous);
      Map<String, Object> result = ai.structured("summary", KnowledgePrompts.INDEX, input,
          schemas
              .object(Map.of("action", schemas.enumeration(List.of("UPDATE", "INSERT")), "content", schemas.string())))
          .data();
      boolean insert = body.isEmpty() || body.size() >= 20 || !"UPDATE".equals(result.get("action"));
      if (insert && !body.isEmpty()) {
        input.put("body", List.of());
        input.put("previous", new ArrayList<>(pairs.subList(Math.max(0, position - 3), position)));
        result = ai.structured("summary", KnowledgePrompts.INDEX, input,
            schemas.object(
                Map.of("action", schemas.enumeration(List.of("UPDATE", "INSERT")), "content", schemas.string())))
            .data();
      }
      if (insert) {
        segment++;
        body = new ArrayList<>();
        previous = new ArrayList<>(pairs.subList(Math.max(0, position - 3), position));
      }
      body.add(next);
      // 문서 갱신마다 본문 직전 최대 3쌍을 같은 방식으로 근거에 포함한다.
      int bodyStart = position - body.size() + 1;
      previous = new ArrayList<>(pairs.subList(Math.max(0, bodyStart - 3), bodyStart));
      List<Object> sources = new ArrayList<>();
      int level = 1;
      for (Map<String, Object> pair : previous) {
        sources.add(source(pair, "CONTEXT"));
        level = Math.max(level, ((Number) pair.get("access_level")).intValue());
      }
      for (Map<String, Object> pair : body) {
        sources.add(source(pair, "USER_ASSERTION"));
        level = Math.max(level, ((Number) pair.get("access_level")).intValue());
      }
      String content = JsonUtils.text(result.get("content"));
      TextValidation.modelText(content, 12000, "검색 문장");
      ConversationSearchDocuments document = new ConversationSearchDocuments();
      document.setSessionId(sessionId);
      document.setSegmentNo(segment);
      document.setContent(content);
      document.setEmbedding(Vectors.format(ai.embed(List.of(content)).getFirst()));
      document.setSources(JsonUtils.write(json, sources));
      document.setAccessLevel(level);
      document.setStatus("READY");
      document.setIndexVersion(1);
      document.setSourceFingerprint(fingerprint(document.getSources()));
      String raw = MessageWriter.formatConversationContent(String.valueOf(next.get("user_text")),
          String.valueOf(next.get("assistant_text")));
      String rawEmbedding = "1".equals(next.get("raw_version")) ? null
          : Vectors.format(ai.embed(List.of(raw)).getFirst());
      long expectedThrough = through;
      boolean saved = Boolean.TRUE.equals(tx.execute(status -> {
        Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
        if (current == null || !Boolean.TRUE.equals(current.get("is_active")))
          return false;
        Map<String, Object> checkpoint = JsonUtils.parseMap(json, current.get("knowledge_state"));
        if (JsonUtils.longValue(checkpoint.get("revision")) != revision
            || (!rebuild && JsonUtils.longValue(checkpoint.get("through")) != expectedThrough))
          return false;
        if (rawEmbedding != null)
          knowledge.updateRawEmbedding(id, raw, rawEmbedding, String.valueOf(next.get("fingerprint")));
        knowledge.insertDocument(document);
        checkpoint.put("version", 1);
        checkpoint.put("through", id);
        checkpoint.put("dirty", true);
        checkpoint.put("rebuild", false);
        checkpoint.remove("retryAt");
        checkpoint.put("leaseUntil", Instant.now().plusSeconds(300).toString());
        knowledge.updateState(sessionId, JsonUtils.write(json, checkpoint));
        return true;
      }));
      if (!saved)
        return;
      through = id;
    }
    tx.executeWithoutResult(status -> {
      Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
      if (current == null)
        return;
      Map<String, Object> checkpoint = JsonUtils.parseMap(json, current.get("knowledge_state"));
      if (JsonUtils.longValue(checkpoint.get("revision")) == revision) {
        checkpoint.put("version", 1);
        checkpoint.put("dirty", false);
        checkpoint.put("rebuild", false);
        checkpoint.remove("retryAt");
        knowledge.updateState(sessionId, JsonUtils.write(json, checkpoint));
      }
    });
  }

  private Map<String, Object> source(Map<String, Object> pair, String role) {
    return Map.of("message_id", String.valueOf(pair.get("id")), "role", role, "fingerprint", pair.get("fingerprint"));
  }

  // 과거 이력은 대화 묶음으로 처리한다. 체크포인트·원문 버전을 저장해 중단 후 이어간다.
  private void indexHistory(Long sessionId, long revision, List<Map<String, Object>> pairs) {
    Map<String, Object> state = JsonUtils.parseMap(json, knowledge.selectSession(sessionId).get("knowledge_state"));
    int position = JsonUtils.bool(state.get("rebuild")) ? 0 : (int) JsonUtils.longValue(state.get("historyPosition"));
    if (position == 0)
      tx.executeWithoutResult(status -> knowledge.updateDocumentsStale(sessionId));
    for (int from = 0; from < pairs.size(); from += 32) {
      List<Map<String, Object>> missing = new ArrayList<>();
      List<String> texts = new ArrayList<>();
      for (Map<String, Object> pair : pairs.subList(from, Math.min(from + 32, pairs.size()))) {
        if ("1".equals(pair.get("raw_version")))
          continue;
        missing.add(pair);
        texts.add(MessageWriter.formatConversationContent(String.valueOf(pair.get("user_text")),
            String.valueOf(pair.get("assistant_text"))));
      }
      if (texts.isEmpty())
        continue;
      List<float[]> vectors = ai.embed(texts);
      for (int i = 0; i < missing.size(); i++) {
        Map<String, Object> pair = missing.get(i);
        knowledge.updateRawEmbedding(((Number) pair.get("id")).longValue(), texts.get(i),
            Vectors.format(vectors.get(i)), String.valueOf(pair.get("fingerprint")));
      }
    }
    int segment = 0;
    List<Map<String, Object>> body = new ArrayList<>();
    if (position > 0) {
      Map<String, Object> latest = knowledge.selectLatestDocument(sessionId);
      if (latest == null)
        throw ApiException.badGateway("과거 인덱싱 체크포인트의 문서가 없습니다.");
      segment = ((Number) latest.get("segment_no")).intValue();
      Set<String> ids = new HashSet<>();
      for (Object item : JsonUtils
          .list(JsonUtils.parseMap(json, "{\"sources\":" + latest.get("source_json") + "}").get("sources"))) {
        if ("USER_ASSERTION".equals(JsonUtils.path(item, "role")))
          ids.add(JsonUtils.text(JsonUtils.path(item, "message_id")));
      }
      for (Map<String, Object> pair : pairs)
        if (ids.contains(String.valueOf(pair.get("id"))))
          body.add(pair);
      if (body.size() >= 20)
        body.clear();
    }
    while (position < pairs.size()) {
      if (Thread.currentThread().isInterrupted())
        return;
      int existing = body.size();
      int end = Math.min(position + 20 - existing, pairs.size());
      List<Map<String, Object>> chunk = new ArrayList<>(body);
      chunk.addAll(pairs.subList(position, end));
      int start = position - existing;
      List<Map<String, Object>> previous = new ArrayList<>(pairs.subList(Math.max(0, start - 3), start));
      Map<String, Object> result = ai.structured("summary", KnowledgePrompts.HISTORY,
          Map.of("pairs", chunk, "previous", previous, "existingCount", existing),
          schemas.object(Map.of("segments",
              schemas.array(schemas.object(
                  Map.of("start", schemas.integer(1, 20), "end", schemas.integer(1, 20), "content", schemas.string())),
                  1, 20))))
          .data();
      int covered = 0;
      List<ConversationSearchDocuments> documents = new ArrayList<>();
      for (Object value : JsonUtils.list(result.get("segments"))) {
        int first = (int) JsonUtils.longValue(JsonUtils.path(value, "start")) - 1;
        int last = (int) JsonUtils.longValue(JsonUtils.path(value, "end"));
        if (first != covered || last <= first || last > chunk.size() || (first == 0 && last < existing))
          throw ApiException.badGateway("검색 문서 구간이 원문 범위와 일치하지 않습니다.");
        covered = last;
        if (first != 0 || existing == 0)
          segment++;
        String content = JsonUtils.text(JsonUtils.path(value, "content"));
        TextValidation.modelText(content, 12000, "검색 문장");
        List<Object> sources = new ArrayList<>();
        int level = 1, globalStart = start + first;
        for (Map<String, Object> pair : pairs.subList(Math.max(0, globalStart - 3), globalStart)) {
          sources.add(source(pair, "CONTEXT"));
          level = Math.max(level, ((Number) pair.get("access_level")).intValue());
        }
        for (Map<String, Object> pair : chunk.subList(first, last)) {
          sources.add(source(pair, "USER_ASSERTION"));
          level = Math.max(level, ((Number) pair.get("access_level")).intValue());
        }
        ConversationSearchDocuments document = new ConversationSearchDocuments();
        document.setSessionId(sessionId);
        document.setSegmentNo(segment);
        document.setContent(content);
        document.setSources(JsonUtils.write(json, sources));
        document.setAccessLevel(level);
        document.setStatus("READY");
        document.setIndexVersion(1);
        document.setSourceFingerprint(fingerprint(document.getSources()));
        documents.add(document);
        body = new ArrayList<>(chunk.subList(first, last));
      }
      if (covered != chunk.size())
        throw ApiException.badGateway("검색 문서에서 원문이 누락됐습니다.");
      List<String> texts = new ArrayList<>();
      for (ConversationSearchDocuments document : documents)
        texts.add(document.getContent());
      List<float[]> vectors = ai.embed(texts);
      for (int i = 0; i < documents.size(); i++)
        documents.get(i).setEmbedding(Vectors.format(vectors.get(i)));
      int nextPosition = end;
      boolean saved = Boolean.TRUE.equals(tx.execute(status -> {
        Map<String, Object> current = knowledge.selectSessionForUpdate(sessionId);
        if (current == null || !Boolean.TRUE.equals(current.get("is_active")))
          return false;
        Map<String, Object> checkpoint = JsonUtils.parseMap(json, current.get("knowledge_state"));
        if (JsonUtils.longValue(checkpoint.get("revision")) != revision)
          return false;
        for (ConversationSearchDocuments document : documents)
          knowledge.insertDocument(document);
        // 전체 구간 생성 전에는 version을 올리지 않아 중단 시 원문 임베딩은 재사용하고 문서는 재구성한다.
        checkpoint.put("dirty", nextPosition < pairs.size());
        checkpoint.put("rebuild", false);
        checkpoint.put("through", pairs.get(nextPosition - 1).get("id"));
        checkpoint.put("historyPosition", nextPosition);
        checkpoint.put("leaseUntil", Instant.now().plusSeconds(300).toString());
        if (nextPosition == pairs.size()) {
          checkpoint.put("version", 1);
          checkpoint.remove("historyPosition");
        }
        checkpoint.remove("retryAt");
        knowledge.updateState(sessionId, JsonUtils.write(json, checkpoint));
        return true;
      }));
      if (!saved)
        return;
      position = end;
      if (body.size() >= 20)
        body = new ArrayList<>();
    }
  }

  public static String fingerprint(String value) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }

  // 접근 권한은 도구 등록 시점뿐 아니라 실행할 때마다 다시 확인한다.
  public void requireAccess(String owner, String actor, int level) {
    if (level < 1 || level > 4 || access.requireCloneAccess(owner, actor) < level)
      throw new ApiException(403, "현재 접근 범위가 변경되었습니다.");
  }

  public List<Map<String, Object>> searchRecords(String owner, String actor, Long viewerSession, int level,
      String query, List<String> keywords, boolean recent, int offset) {
    requireAccess(owner, actor, level);
    TextValidation.text(query, 8000, "검색어");
    if (offset < 0 || offset > 100)
      throw ApiException.badGateway("검색 범위를 확인해 주세요.");
    List<String> escaped = normalizeKeywordPatterns(keywords);
    String vector = Vectors.format(ai.embed(List.of(query)).getFirst());
    return knowledge.selectAllSearchResults(owner, viewerSession == null ? null : actor, viewerSession, level, recent,
        vector, escaped, offset);
  }

  public List<Object> getConversationWindow(String owner, String actor, boolean viewer, int level, Long id, int before,
      int after) {
    requireAccess(owner, actor, level);
    if (before < 0 || before > 5 || after < 0 || after > 5)
      throw ApiException.badGateway("앞뒤 문맥은 각각 최대 5쌍입니다.");
    List<Object> result = new ArrayList<>();
    boolean gap = false;
    for (Map<String, Object> pair : knowledge.selectAllConversationWindow(owner, viewer ? actor : null, id, before,
        after)) {
      if (Boolean.TRUE.equals(pair.get("excluded")) || ((Number) pair.get("access_level")).intValue() > level) {
        if (!gap)
          result.add(Map.of("restricted", true));
        gap = true;
        continue;
      }
      gap = false;
      Map<String, Object> item = JsonUtils.object();
      item.put("id", (viewer ? "viewer:" : "") + pair.get("id"));
      item.put("messageId", String.valueOf(pair.get("id")));
      item.put("sessionId", String.valueOf(pair.get("session_id")));
      item.put("userText", pair.get("user_text"));
      item.put("assistantText", pair.get("assistant_text"));
      item.put("content", pair.get("user_text"));
      item.put("scope", viewer ? "VIEWER_CONVERSATION" : "OWNER_FACT");
      result.add(item);
    }
    linkReadContext(result, (viewer ? "viewer:" : "") + id);
    return result;
  }

    // 검색 도구가 답변 모델에 반환하기 전에 관련 문맥 원문을 보완한다.
    public List<Object> completeSearchSources(String owner, String actor, int level, List<Object> snapshots, List<Object> anchorIds) {
        return prepareOwnerSources(owner, actor, level, snapshots, anchorIds, true);
    }

    // 평가에서는 답변 모델에 이미 제공한 자료만 재검사하며 새로운 원문을 추가하지 않는다.
    public List<Object> revalidateReliabilitySources(String owner, String actor, int level, List<Object> snapshots) {
        return prepareOwnerSources(owner, actor, level, snapshots, List.of(), false);
    }

    private List<Object> prepareOwnerSources(String owner, String actor, int level, List<Object> snapshots, List<Object> anchorIds, boolean expand) {
        requireAccess(owner, actor, level);
        Map<String, Map<String, Object>> sources = new LinkedHashMap<>();
        Map<Long, String> canonical = new LinkedHashMap<>();
        for (Object value : snapshots) {
            Map<String, Object> source = JsonUtils.copy(JsonUtils.map(value));
            String id = JsonUtils.text(source.get("id"));
            String type = JsonUtils.text(source.get("type"));
            if ("MEMBER_INFORMATION".equals(type)) {
                Map<String, Object> currentInformation = MemberInformation.visible(
                    JsonUtils.parseMap(json, members.requireMember(owner).get("information")), level);
                if (!currentInformation.equals(JsonUtils.map(source.get("memberInformation")))) continue;
            }
            if ("PROFILE".equals(type) && !CloneTools.isProfileElementVisible(id, level)) continue;
            if (List.of("SESSION_RAG", "MEMORY").contains(type)) {
                Map<String, Object> record = "MEMORY".equals(type)
                    ? evidenceDao.selectOwnerMemory(Long.valueOf(id.replaceFirst("^memory:", "")), owner)
                    : evidenceDao.selectOwnerRecord(Long.valueOf(id), owner);
                if (record == null || !(record.get("access_level") instanceof Number accessLevel) || accessLevel.intValue() > level)
                    continue;
                Long messageId = "MEMORY".equals(type)
                    ? ((Number) record.get("session_record_id")).longValue() : Long.valueOf(id);
                List<Object> current = getConversationWindow(owner, actor, false, level, messageId, 0, 0);
                if (current.isEmpty() || JsonUtils.bool(JsonUtils.path(current.getFirst(), "restricted"))) continue;
                // 답변 생성 이후 원문이 바뀌었다면 새 내용으로 평가 근거를 대체하지 않는다.
                if (!expand && (!JsonUtils.text(source.get("userText")).equals(JsonUtils.text(JsonUtils.path(current.getFirst(), "userText")))
                    || !JsonUtils.text(source.get("assistantText")).equals(JsonUtils.text(JsonUtils.path(current.getFirst(), "assistantText")))))
                    continue;
                List<Object> contextIds = new ArrayList<>(JsonUtils.list(source.get("contextIds")));
                source.putAll(JsonUtils.map(current.getFirst()));
                source.put("contextIds", contextIds);
                source.put("id", id);
                source.put("type", type);
                canonical.putIfAbsent(messageId, id);
            }
            sources.put(id, source);
        }

        List<Long> anchors = new ArrayList<>();
        for (Object cited : anchorIds) {
            Map<String, Object> source = sources.get(JsonUtils.text(cited));
            if (source == null || !List.of("SESSION_RAG", "MEMORY").contains(JsonUtils.text(source.get("type")))) continue;
            Long id = Long.valueOf(JsonUtils.text(source.get("messageId")));
            if (!anchors.contains(id)) anchors.add(id);
        }
        Set<Long> documents = new LinkedHashSet<>();
        Map<Long, Set<String>> documentSources = new LinkedHashMap<>();
        if (expand && !anchors.isEmpty() && isKnowledgeSearchAvailable()) {
            for (Map<String, Object> record : knowledge.selectAllLinkedContextRecords(owner, level, anchors)) {
                Long messageId = ((Number) record.get("id")).longValue();
                String id = canonical.computeIfAbsent(messageId, ignored -> messageId.toString());
                Long documentId = ((Number) record.get("document_id")).longValue();
                documents.add(documentId);
                documentSources.computeIfAbsent(documentId, ignored -> new LinkedHashSet<>()).add(id);
                if (!sources.containsKey(id)) {
                    Map<String, Object> source = JsonUtils.object();
                    source.put("id", id);
                    source.put("messageId", messageId.toString());
                    source.put("sessionId", String.valueOf(record.get("session_id")));
                    source.put("type", "SESSION_RAG");
                    source.put("scope", "OWNER_FACT");
                    source.put("content", record.get("user_text"));
                    source.put("userText", record.get("user_text"));
                    source.put("assistantText", record.get("assistant_text"));
                    sources.put(id, source);
                }
            }
        }
        // 보완된 원문 자체가 답변에 인용돼도 같은 문맥의 원문을 평가 근거로 연결한다.
        for (Set<String> group : documentSources.values()) {
            for (String id : group) {
                Map<String, Object> source = sources.get(id);
                Set<Object> contextIds = new LinkedHashSet<>(JsonUtils.list(source.get("contextIds")));
                for (String related : group) if (!id.equals(related)) contextIds.add(related);
                source.put("contextIds", new ArrayList<>(contextIds));
            }
        }
        // 현재 조회 가능한 같은 대화방의 관련 원문만 평가 묶음에 남긴다.
        for (Map<String, Object> source : sources.values()) {
            List<Object> valid = new ArrayList<>();
            for (Object value : JsonUtils.list(source.get("contextIds"))) {
                Map<String, Object> related = sources.get(JsonUtils.text(value));
                if (related != null && JsonUtils.text(source.get("sessionId")).equals(JsonUtils.text(related.get("sessionId"))))
                    valid.add(value);
            }
            source.put("contextIds", valid);
        }
        LoggerFactory.getLogger(getClass()).info("knowledge_source_context req={} phase={} anchorIds={} documents={} sourceIds={}",
            com.example.everme.common.Log.requestNumber(), expand ? "search" : "reliability_recheck", anchorIds, documents, sources.keySet());
        return new ArrayList<>(sources.values());
    }

  // 소유자의 최신 원문·삭제 상태·현재 등급을 다시 확인한 장기기억과 해석용 직전 문답만 반환한다.
  public List<Object> searchVerifiedArchivedMemories(String owner, String actor, String query, int level,
      KnowledgeToolSession session) {
    return searchVerifiedArchivedMemories(owner, actor, query, level, session, "");
  }

  // 유사도 컷을 유지하며 8개씩 최대 24개 후보를 확인한다. 커서는 요청·검색어·권한 범위에 묶는다.
  public List<Object> searchVerifiedArchivedMemories(String owner, String actor, String query, int level,
      KnowledgeToolSession session, String cursor) {
    requireAccess(owner, actor, level);
    List<Object> result = new ArrayList<>();
    String key = JsonUtils.write(json, List.of("archive", owner, actor, level, query));
    int offset = session.resolveCursorOffset(cursor, key);
    List<Document> snapshot = session.archivedCandidates(key, () -> searchArchivedMemories(owner, query, level, 24));
    int end = Math.min(offset + 8, snapshot.size());
    if (offset > snapshot.size()) throw ApiException.badGateway("검색 커서가 유효하지 않습니다.");
    List<Document> candidates = snapshot.subList(offset, end);
    session.archiveNextCursor(end < snapshot.size() ? session.createCursor(key, end) : "");
    LoggerFactory.getLogger(getClass()).info("memory_search_page req={} queryHash={} offset={} count={} hasNext={}",
        com.example.everme.common.Log.requestNumber(), fingerprint(query), offset, candidates.size(), end < snapshot.size());
    LoggerFactory.getLogger(getClass()).info("memory_search req={} level={} queryHash={} candidates={}",
        com.example.everme.common.Log.requestNumber(), level, com.example.everme.common.Log.fingerprint(query),
        candidates.stream().map(document -> Map.of("id", document.getId(), "similarity", String.valueOf(document.getScore()))).toList());
    for (Document document : candidates) {
      Map<String, Object> stored = evidenceDao.selectOwnerMemory(Long.valueOf(document.getId()), owner);
      if (stored == null || !(stored.get("access_level") instanceof Number accessLevel) || accessLevel.intValue() > level)
        continue;
      if (session.excludes(stored.get("session_id"))) continue;
      Long sourceId = ((Number) stored.get("session_record_id")).longValue();
      if (session.seen(sourceId.toString())) continue;
      List<Object> window = getConversationWindow(owner, actor, false, level, sourceId, 1, 0);
      Map<String, Object> anchor = null;
      for (Object value : window) {
        Map<String, Object> item = JsonUtils.map(value);
        if (sourceId.toString().equals(JsonUtils.text(item.get("messageId")))) anchor = item;
      }
      if (anchor == null) continue;
      String memoryId = "memory:" + document.getId();
      anchor.put("id", memoryId);
      anchor.put("route", "MEMORY");
      List<String> related = new ArrayList<>();
      for (Object id : JsonUtils.list(anchor.get("contextIds"))) related.add(session.canonicalId(JsonUtils.text(id)));
      anchor.put("contextIds", related);
      if (document.getScore() != null) anchor.put("similarity", document.getScore());
      for (Object value : window) {
        Map<String, Object> item = JsonUtils.map(value);
        String source = JsonUtils.text(item.get("messageId"));
        if (source.isBlank()) continue;
        if (sourceId.toString().equals(JsonUtils.text(item.get("contextOf")))) item.put("contextOf", memoryId);
        if (!session.seen(source)) result.add(item);
      }
      session.read(window);
    }
    LoggerFactory.getLogger(getClass()).info("memory_search_result req={} ids={}",
        com.example.everme.common.Log.requestNumber(), result.stream().map(item -> JsonUtils.text(JsonUtils.path(item, "id"))).toList());
    return result;
  }

  // 접근할 수 없는 문답을 건너뛰어 연결하지 않고, 실제 읽은 연속 문답의 관계를 근거에 보존한다.
  private static void linkReadContext(List<Object> items, String anchorId) {
    int anchor = -1;
    for (int i = 0; i < items.size(); i++)
      if (anchorId.equals(JsonUtils.text(JsonUtils.path(items.get(i), "id")))) anchor = i;
    if (anchor < 0) return;
    List<String> ids = new ArrayList<>();
    for (int direction : new int[] {-1, 1}) {
      for (int i = anchor + direction; i >= 0 && i < items.size(); i += direction) {
        Map<String, Object> item = JsonUtils.map(items.get(i));
        if (JsonUtils.bool(item.get("restricted"))) break;
        String id = JsonUtils.text(item.get("id"));
        if (id.isBlank()) continue;
        item.put("contextOf", anchorId);
        item.put("position", direction < 0 ? "before" : "after");
        ids.add(id);
      }
    }
    JsonUtils.map(items.get(anchor)).put("contextIds", ids);
  }

  @PreDestroy
  public void close() {
    indexing.shutdownNow();
  }

  private List<float[]> embedViewerHistory(List<Map<String, Object>> pairs) {
    List<String> texts = new ArrayList<>();
    for (Map<String, Object> pair : pairs)
      texts.add(MessageWriter.formatConversationContent(String.valueOf(pair.get("user_text")),
          String.valueOf(pair.get("assistant_text"))));
    return ai.embed(texts);
  }

  public Map<String, List<Map<String, Object>>> getNeighborOwnerMessages(String ownerEmail, List<String> anchorIds,
      int maxAccessLevel, Set<String> seen) {
    Map<String, List<Map<String, Object>>> result = new LinkedHashMap<String, List<Map<String, Object>>>();
    List<Long> ids = new ArrayList<Long>();
    for (String anchorId : anchorIds) {
      try {
        ids.add(Long.valueOf(anchorId));
      } catch (NumberFormatException notMessageId) {
        // 장기 기억(memory:) 등 원문 id가 아닌 근거는 앞뒤 문맥이 없다.
      }
    }
    if (ids.isEmpty())
      return result;
    for (Map<String, Object> row : evidenceDao.selectAllNeighborOwnerRecords(ownerEmail, ids, maxAccessLevel)) {
      String id = String.valueOf(row.get("id"));
      if (!seen.add(id))
        continue;
      Map<String, Object> neighbor = JsonUtils.object();
      neighbor.put("id", id);
      neighbor.put("position", JsonUtils.text(row.get("position")));
      neighbor.put("content", JsonUtils.text(row.get("user_text")));
      neighbor.put("sessionId", String.valueOf(row.get("session_id")));
      String anchorId = String.valueOf(row.get("anchor_id"));
      List<Map<String, Object>> list = result.get(anchorId);
      if (list == null) {
        list = new ArrayList<Map<String, Object>>();
        result.put(anchorId, list);
      }
      list.add(neighbor);
    }
    return result;
  }

  public List<Map<String, Object>> searchOwnerMessagesByKeywords(String ownerEmail, String query, List<String> keywords,
      int maxAccessLevel, int limit) {
    return searchOwnerMessagesByKeywords(ownerEmail, query, keywords, maxAccessLevel, limit, true);
  }

  // 전체 검색은 활성 소유자 원문 전체, 최근 검색은 최신 100쌍으로 키워드 조회 범위를 제한한다.
  public List<Map<String, Object>> searchOwnerMessagesByKeywords(String ownerEmail, String query, List<String> keywords,
      int maxAccessLevel, int limit, boolean recent) {
    List<String> patterns = normalizeKeywordPatterns(keywords);
    if (patterns.isEmpty())
      return new ArrayList<Map<String, Object>>();
    List<Long> ids = new ArrayList<Long>();
    if (recent) for (Map<String, Object> row : messageDao.selectAllRecentOwnerMessages(ownerEmail)) {
      ids.add(((Number) row.get("id")).longValue());
    }
    if (recent && ids.isEmpty())
      return new ArrayList<Map<String, Object>>();
    // 근거 패널의 관련도를 다른 출처와 같은 기준으로 보여 주려고 검색어 임베딩과의 유사도를 함께 계산한다.
    // 임베딩 호출이 실패해도 키워드 결과는 돌려주고 유사도만 비운다.
    String queryVector = null;
    try {
      queryVector = Vectors.format(ai.embed(List.of(query)).get(0));
    } catch (ApiException failure) {
      queryVector = null;
    }
    return evidenceDao.selectAllKeywordOwnerRecords(ownerEmail, recent ? ids : null, patterns, maxAccessLevel, queryVector, limit);
  }

  // 공백을 정리하고 길이가 맞는 키워드만 중복 없이 최대 5개 남긴 뒤 LIKE 특수문자(\ % _)를 이스케이프한다.
  private List<String> normalizeKeywordPatterns(List<String> keywords) {
    Set<String> unique = new LinkedHashSet<String>();
    if (keywords != null) {
      for (String keyword : keywords) {
        if (keyword == null)
          continue;
        String trimmed = keyword.strip();
        if (trimmed.length() < MIN_KEYWORD_LENGTH || trimmed.length() > MAX_KEYWORD_LENGTH)
          continue;
        unique.add(trimmed);
        if (unique.size() >= MAX_KEYWORDS)
          break;
      }
    }
    List<String> patterns = new ArrayList<String>();
    for (String keyword : unique) {
      patterns.add(keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"));
    }
    return patterns;
  }
}
