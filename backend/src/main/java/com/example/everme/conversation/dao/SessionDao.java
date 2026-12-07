package com.example.everme.conversation.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;


@Mapper
public interface SessionDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자와 주제를 지정해 소유자 대화 세션을 생성한다.
  void insertOwnerSession(@Param("sessionId") Long sessionId, @Param("ownerEmail") String ownerEmail, @Param("topic") String topic);

  // 소유자와 정보이용자를 지정해 대변인 대화 세션을 생성한다.
  void insertViewerSession(@Param("sessionId") Long sessionId, @Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("analysis") String analysis);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 세션의 분석 초안과 부가 정보를 analysis JSON에 갱신한다.
  int updateSessionAnalysis(@Param("sessionId") Long sessionId, @Param("analysis") String analysis);

  // 본인 소유자 대화의 빈 제목 또는 임시 제목만 자동 제목으로 변경한다.
  int updateOwnerSessionAutoTopic(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId, @Param("topic") String topic);

  // 본인 소유의 대화 세션 제목만 변경한다.
  int updateOwnerSessionTopic(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId, @Param("topic") String topic);

  // 본인 대변인 대화 제목을 수동 변경한다.
  int updateViewerSessionTopic(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId, @Param("topic") String topic);

  // 제목이 아직 없는 대변인 대화에만 자동 제목을 저장한다.
  int updateViewerSessionAutoTopic(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId, @Param("topic") String topic);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 본인 대변인 세션을 비활성화하고 버전을 증가시킨다.
  int deleteViewerSession(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId);

  // 논리 삭제: 활성 메시지가 없는 본인 대변인 세션만 비활성화한다.
  int deleteEmptyViewerSession(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId);

  // 논리 삭제: 본인 소유 대화 세션의 삭제 시각을 기록한다.
  int deleteOwnerSession(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId);

  int deleteEmptyOwnerSession(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자 소유 여부와 대화 종류를 조건으로 세션 한 건을 조회한다.
  Map<String, Object> selectOwnerSession(@Param("ownerEmail") String ownerEmail, @Param("sessionId") Long sessionId);

  // 세션 행을 잠그고 참여자·문맥 키·분석 정보를 조회한다.
  Map<String, Object> selectSessionForUpdate(@Param("sessionId") Long sessionId);

  // 세션의 소유자 ID를 조회한다.
  String selectSessionOwner(@Param("sessionId") Long sessionId);

  // 잠금 없이 세션의 소유자·정보이용자·대화 종류를 조회한다.
  Map<String, Object> selectSessionParticipants(@Param("sessionId") Long sessionId);

  // 지정한 소유자·정보이용자 조합의 최신 대변인 대화 세션을 조회한다.
  Map<String, Object> selectCurrentViewerSession(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail);

  // 지정한 소유자·정보이용자 조합의 대변인 대화 세션 한 건을 조회한다. 다른 사람의 세션이면 결과가 없다.
  Map<String, Object> selectViewerSession(@Param("sessionId") Long sessionId, @Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자의 대화 세션 목록을 최신순으로 조회한다.
  List<Map<String, Object>> selectAllOwnerSessions(@Param("ownerEmail") String ownerEmail);

  // 정보이용자의 대변인 대화 중 질문이 있고 지금 이용 권한이 있는 클론과의 대화를 마지막 질문 순으로 조회한다.
  List<Map<String, Object>> selectAllViewerSessions(@Param("viewerEmail") String viewerEmail);
}
