package com.example.everme.lab.service;

import com.example.everme.lab.support.LabMessageWriter;

import com.example.everme.lab.ai.LabAi;
import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabVectors;
import com.example.everme.lab.dao.LabSessionDao;
import com.example.everme.lab.dao.LabMessageDao;
import com.example.everme.lab.dao.LabMemoryDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 장기기억 보관과 소유자·정보이용자 범위별 벡터 검색을 담당한다.
@Service
@Profile("clone-lab")
public class LabMemoryService {
  private final PgVectorStore context;
  private final PgVectorStore memory;
  private final LabSessionDao labSessionDao;
  private final LabMessageDao labMessageDao;
  private final LabMemoryDao labMemoryDao;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final LabMemberService records;
  private final LabAi ai;

  public LabMemoryService(@Qualifier("labContextStore") PgVectorStore context, @Qualifier("labMemoryStore") PgVectorStore memory, LabSessionDao labSessionDao, LabMessageDao labMessageDao, LabMemoryDao labMemoryDao, ObjectMapper json, TransactionTemplate tx, LabMemberService records, LabAi ai) {
    this.context = context;
    this.memory = memory;
    this.labSessionDao = labSessionDao;
    this.labMessageDao = labMessageDao;
    this.labMemoryDao = labMemoryDao;
    this.json = json;
    this.tx = tx;
    this.records = records;
    this.ai = ai;
  }

  // 소유자의 최신 100쌍 범위에서 관련 원문을 벡터 검색한다.
  public List<Document> context(String owner, Long session, String question) {
    // 보관 원문은 이력에 남기되 최근 100쌍만 벡터 검색 대상으로 제한한다.
    List<Object> candidates =
        labMessageDao.selectAllRecentOwnerMessages(owner).stream()
            .map(row -> (Object) Long.valueOf(row.get("id").toString()).toString())
            .toList();
    if (candidates.isEmpty()) return List.of();
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    var filter = builder.and(scope(owner, owner, "owner"), builder.in("message_id", candidates));
    if (session != null) filter = builder.and(filter, builder.eq("session_id", session.toString()));
    return context.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(8)
            .similarityThreshold(0.35)
            .filterExpression(filter.build())
            .build());
  }

  // 정보이용자와 현재 세션의 범위를 확인하고 본인 대화 이력을 검색한다.
  public List<Document> viewerHistory(String owner, String viewer, Long session, String question) {
    Map<String, Object> selected = labSessionDao.selectSessionParticipants(session);
    if (selected == null
        || !owner.equals((String) selected.get("owner_email"))
        || !viewer.equals((String) selected.get("viewer_email"))
        || !"viewer".equals(selected.get("conversation_type").toString())) {
      throw LabException.invalid("정보이용자 대화방 접근 범위가 올바르지 않습니다.");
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
  public List<Document> memories(String owner, String question) {
    return memory.similaritySearch(
        SearchRequest.builder()
            .query(question)
            .topK(8)
            .similarityThreshold(0.35)
            .filterExpression(scope(owner, owner, "owner").build())
            .build());
  }

  private FilterExpressionBuilder.Op scope(String owner, String actor, String type) {
    FilterExpressionBuilder builder = new FilterExpressionBuilder();
    return builder.and(builder.eq("owner_email", owner),
        builder.and(builder.eq("viewer_email", actor), builder.eq("conversation_type", type)));
  }

  // 저장과 임베딩이 완료된 오래된 소유자 원문을 장기기억으로 보관한다.
  public void retain(String owner, String actor, String type) {
    if (!"owner".equals(type)) return;
    for (Map<String, Object> row : labMemoryDao.selectAllOverflowMessages(owner)) {
      Long id = ((Number) row.get("id")).longValue();
      if (!labMemoryDao.selectArchiveReady(id)) continue;
      labMemoryDao.insertArchivedMemory(id);
      labMessageDao.updateMessageStatus(id, "archived");
    }
  }

  // 정보이용자 이력에서 검색 전에 누락된 임베딩을 보완한다.
  public void prepareViewerHistory(String owner, String viewer, Long session) {
    while (true) {
      List<Map<String, Object>> missing = labMessageDao.selectAllViewerMessagesWithoutEmbedding(owner, viewer, session);
      if (missing.isEmpty()) {
        return;
      }
      List<float[]> vectors = embedViewerHistory(missing);
      for (int i = 0; i < missing.size(); i++) {
        labMessageDao.updateMessageEmbedding(
                ((Number) missing.get(i).get("id")).longValue(), LabVectors.format(vectors.get(i)));
      }
    }
  }

  private List<float[]> embedViewerHistory(List<Map<String, Object>> pairs) {
    return ai.embed(
        pairs.stream()
            .map(
                pair -> LabMessageWriter.content(
                    pair.get("user_text").toString(), pair.get("assistant_text").toString()))
            .toList());
  }

  // 소유자 원문의 누락 임베딩을 외부 호출 후 짧은 트랜잭션으로 보완한다.
  void repairEmbeddings(String user) {
    List<Map<String, Object>> missing = labMessageDao.selectAllOwnerMessagesWithoutEmbedding(user);
    for (int offset = 0; offset < missing.size(); offset += 100) {
      List<Map<String, Object>> group = missing.subList(offset, Math.min(offset + 100, missing.size()));
      List<float[]> vectors = ai.embed(group.stream().map(row -> row.get("user_text").toString()).toList());
      if (vectors.size() != group.size())
        throw LabException.invalid("대화 임베딩 개수가 다릅니다.");
      tx.executeWithoutResult(
          status -> {
            records.lockMember(user);
            for (int i = 0; i < group.size(); i++)
              labMessageDao.updateMessageEmbedding(
                      ((Number) group.get(i).get("id")).longValue(), LabVectors.format(vectors.get(i)));
            retain(user, user, "owner");
          });
    }
  }
}
