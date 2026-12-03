package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.exception.ApiException;
import com.example.everme.common.Vectors;
import com.example.everme.dao.EvidenceDao;
import com.example.everme.dao.MessageDao;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

// 정보이용자 답변의 기억 검색 도구가 쓰는 키워드 검색. 벡터 검색과 같은 최근 100쌍 안에서 단어가 들어 있는 소유자 원문을 찾는다.
// 벡터 검색은 긴 원문에 여러 정보가 섞이면 점수가 낮아져 놓친다. 키워드 검색은 글자 포함 여부로 찾아 이를 보완한다.
// 소유자 원문 테이블은 읽기만 한다. 최근 100쌍의 범위는 기존 조회(MessageDao.selectAllRecentOwnerMessages)를 그대로 따른다.
@Service
@Profile("!clone-lab")
public class KeywordSearchService {
  // 한 번에 받는 최대 키워드 수와 키워드 길이 제한. 한 글자 단어는 엉뚱한 원문이 많이 걸려 받지 않는다.
  private static final int MAX_KEYWORDS = 5;
  private static final int MIN_KEYWORD_LENGTH = 2;
  private static final int MAX_KEYWORD_LENGTH = 20;

  private final MessageDao messageDao;
  private final EvidenceDao evidenceDao;
  private final Ai ai;

  public KeywordSearchService(MessageDao messageDao, EvidenceDao evidenceDao, Ai ai) {
    this.messageDao = messageDao;
    this.evidenceDao = evidenceDao;
    this.ai = ai;
  }

  // 키워드가 들어 있는 허용 등급 이하의 최근 원문을 맞은 키워드 수가 많은 순으로 최대 limit건 조회한다.
  // 결과 행: id, session_id, user_text, matched(맞은 키워드 수), similarity(검색어와의 벡터 유사도, 화면 관련도 표시용)
  public List<Map<String, Object>> search(String ownerEmail, String query, List<String> keywords, int maxAccessLevel, int limit) {
    List<String> patterns = patterns(keywords);
    if (patterns.isEmpty()) return new ArrayList<Map<String, Object>>();
    List<Long> ids = new ArrayList<Long>();
    for (Map<String, Object> row : messageDao.selectAllRecentOwnerMessages(ownerEmail)) {
      ids.add(((Number) row.get("id")).longValue());
    }
    if (ids.isEmpty()) return new ArrayList<Map<String, Object>>();
    // 근거 패널의 관련도를 다른 출처와 같은 기준으로 보여 주려고 검색어 임베딩과의 유사도를 함께 계산한다.
    // 임베딩 호출이 실패해도 키워드 결과는 돌려주고 유사도만 비운다.
    String queryVector = null;
    try {
      queryVector = Vectors.format(ai.embed(List.of(query)).get(0));
    } catch (ApiException failure) {
      queryVector = null;
    }
    return evidenceDao.selectAllKeywordOwnerRecords(ownerEmail, ids, patterns, maxAccessLevel, queryVector, limit);
  }

  // 공백을 정리하고 길이가 맞는 키워드만 중복 없이 최대 5개 남긴 뒤 LIKE 특수문자(\ % _)를 이스케이프한다.
  private List<String> patterns(List<String> keywords) {
    Set<String> unique = new LinkedHashSet<String>();
    if (keywords != null) {
      for (String keyword : keywords) {
        if (keyword == null) continue;
        String trimmed = keyword.strip();
        if (trimmed.length() < MIN_KEYWORD_LENGTH || trimmed.length() > MAX_KEYWORD_LENGTH) continue;
        unique.add(trimmed);
        if (unique.size() >= MAX_KEYWORDS) break;
      }
    }
    List<String> patterns = new ArrayList<String>();
    for (String keyword : unique) {
      patterns.add(keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"));
    }
    return patterns;
  }
}
