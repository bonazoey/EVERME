package com.example.everme.conversation.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import com.example.everme.conversation.entity.ConversationSearchDocuments;

@Mapper
public interface ConversationSearchDao {
  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------
  // 같은 구간의 검색 문서를 원문 fingerprint와 함께 저장한다.
  int insertDocument(@Param("document") ConversationSearchDocuments document);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------
  // 세션의 검색 작업 체크포인트를 잠금 이후 갱신한다.
  int updateState(@Param("sessionId") Long sessionId, @Param("state") String state);
  // 재임베딩한 원문과 기존 장기기억 복사본을 함께 갱신한다.
  int updateRawEmbedding(@Param("id") Long id, @Param("content") String content, @Param("embedding") String embedding, @Param("fingerprint") String fingerprint);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------
  // 논리 삭제: 재구성하는 세션의 기존 검색 문서를 조회에서 제외한다.
  int updateDocumentsStale(@Param("sessionId") Long sessionId);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------
  // 검색 스키마 적용 여부만 확인한다.
  boolean selectSearchSchemaReady();
  // 체크포인트 저장 직전 세션 잠금을 얻는다.
  Map<String, Object> selectSessionForUpdate(@Param("sessionId") Long sessionId);
  // 세션의 현재 검색 체크포인트를 조회한다.
  Map<String, Object> selectSession(@Param("sessionId") Long sessionId);
  // 최신 검색 문서와 본문 범위를 조회한다.
  Map<String, Object> selectLatestDocument(@Param("sessionId") Long sessionId);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------
  // 원문 변경·미처리·구버전인 활성 세션을 조회한다.
  List<Long> selectAllPendingSessions(@Param("version") int version, @Param("limit") int limit);
  // 활성·비합성 원문과 변경 감지 fingerprint를 시간순으로 읽는다.
  List<Map<String, Object>> selectAllIndexPairs(@Param("sessionId") Long sessionId);
  // 서버가 고정한 참여자·등급과 최근 범위 안에서 원문·문맥 문서를 검색한다.
  List<Map<String, Object>> selectAllSearchResults(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId, @Param("maxAccessLevel") int maxAccessLevel, @Param("recent") boolean recent, @Param("queryVector") String queryVector, @Param("keywords") List<String> keywords, @Param("offset") int offset);
  // 기준 원문이 속한 활성 대화방의 앞뒤 문답을 읽는다. 권한 밖 행도 위치 확인용으로 반환한다.
  List<Map<String, Object>> selectAllConversationWindow(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("id") Long id, @Param("beforePairs") int beforePairs, @Param("afterPairs") int afterPairs);

    // 인용 원문을 포함한 유효 문맥 문서의 관련 원문을 현재 소유자·등급 범위로 조회한다.
    List<Map<String, Object>> selectAllReliabilityContextRecords(@Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel, @Param("messageIds") List<Long> messageIds);
}
