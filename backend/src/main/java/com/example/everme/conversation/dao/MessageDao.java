package com.example.everme.conversation.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MessageDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 원문·임베딩·메타데이터·상태를 session_messages에 등록한다.
  void insertSessionMessage(@Param("id") Long id, @Param("content") String content, @Param("embedding") String embedding, @Param("metadata") String metadata, @Param("status") String status);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 대화 원문 한 건의 임베딩 벡터를 갱신한다.
  void updateMessageEmbedding(@Param("id") Long id, @Param("embedding") String embedding);

  // 분석 초안이 무효화된 세션의 분석 완료 원문을 대기 상태로 되돌린다.
  void updateMessagesPending(@Param("sessionId") Long sessionId);

  // 지정한 대화 원문 한 건의 처리 상태를 변경한다.
  void updateMessageStatus(@Param("id") Long id, @Param("status") String status);

  // 분석되지 않은 원문과 재생성 답변을 이전 값 확인 후 함께 갱신한다.
  int updateOwnerMessageReply(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId, @Param("id") Long id, @Param("userText") String userText, @Param("assistantText") String assistantText, @Param("previousUserText") String previousUserText, @Param("previousAssistantText") String previousAssistantText, @Param("metadata") String metadata, @Param("embedding") String embedding);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 분석 전 본인 소유자 발언에 삭제 시각을 기록한다.
  int deleteOwnerMessage(@Param("ownerEmail") String ownerEmail,
      @Param("sessionId") Long sessionId, @Param("id") Long id);

  // 논리 삭제: 본인 대변인 대화의 질문·답변 쌍에 삭제 시각을 기록한다.
  int deleteViewerMessage(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId, @Param("id") Long id);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 로그인 회원의 사용자 대화에서 공백이 아닌 사용자 메시지 수를 조회한다.
  long selectUserMessageCount(@Param("ownerEmail") String ownerEmail);

  Map<String, Object> selectOwnerMessage(@Param("ownerEmail") String ownerEmail,
      @Param("sessionId") Long sessionId, @Param("id") Long id);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 세션의 모든 질문·답변 원문을 대화 순번대로 조회한다.
  List<Map<String, Object>> selectAllSessionPairs(@Param("sessionId") Long sessionId);

  // 중복 반영 방지를 위해 이미 프로필에 반영된 사용자 발언을 조회한다.
  List<Map<String, Object>> selectAllSavedSources(@Param("ownerEmail") String ownerEmail);

  // 소유자·정보이용자·세션 범위를 확인해 대변인 대화 이력을 조회한다.
  List<Map<String, Object>> selectAllViewerMessages(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId);

  // 현재 정보이용자 세션에서 임베딩이 없는 원문을 최대 32쌍 조회한다.
  List<Map<String, Object>> selectAllViewerMessagesWithoutEmbedding(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId);

  // 세션의 전체 대화 원문과 상태를 증가 순번대로 조회한다.
  List<Map<String, Object>> selectAllSessionMessages(@Param("sessionId") Long sessionId);

  // 소유자의 전체 사용자 대화에서 최신 100쌍을 선정해 순서대로 조회한다.
  List<Map<String, Object>> selectAllRecentOwnerMessages(@Param("ownerEmail") String ownerEmail);

  // 활성 소유자 대화에서 삭제·가상 기록을 제외한 전체 검색 대상 ID를 조회한다.
  List<Long> selectAllOwnerSearchMessageIds(@Param("ownerEmail") String ownerEmail);



  // 평가 근거 ID의 원문을 소유자 대화 범위에서만 조회한다.
  List<Map<String, Object>> selectAllAssessmentSources(@Param("ownerEmail") String ownerEmail, @Param("ids") List<Long> ids);
}
