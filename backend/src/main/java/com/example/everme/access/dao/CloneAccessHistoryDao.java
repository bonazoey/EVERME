package com.example.everme.access.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// 정보이용자의 클론 접근·이용 이력(clone_access_history)을 기록하고 소유자에게 보여 준다. FR-078
@Mapper
public interface CloneAccessHistoryDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 접근 한 건을 기록한다. result는 access_result(allowed·denied·error) 값이다. 질문·답변 본문은 기록하지 않는다.
  int insertCloneAccessHistory(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("sessionId") Long sessionId, @Param("action") String action, @Param("result") String result, @Param("reasonCode") String reasonCode, @Param("accessLevel") Integer accessLevel);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자 클론의 접근 이력 건수를 조회한다. viewerEmail이 있으면 그 정보이용자의 건수만, hideRoutine이면 허용된 대화 시작·근거 조회를 빼고 센다.
  long selectCloneAccessHistoryCount(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("hideRoutine") boolean hideRoutine);

  // 소유자 클론에 접근한 적 있는 정보이용자 수를 조회한다.
  long selectCloneAccessViewerCount(@Param("ownerEmail") String ownerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자 클론의 접근 이력을 최신순으로 limit건씩 조회한다(정보이용자 이름, 허용된 질문 기록의 질문 원문 포함). viewerEmail이 있으면 그 정보이용자 것만, hideRoutine이면 허용된 대화 시작·근거 조회를 빼고 조회한다.
  List<Map<String, Object>> selectAllCloneAccessHistoryForOwner(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail, @Param("hideRoutine") boolean hideRoutine, @Param("limit") int limit, @Param("offset") int offset);

  // 정보이용자마다 마지막 질문·거부 시각, 이용 통계(전체·질문 수), 현재 권한 등급·상태·그룹을 최근 접근순으로 limit명씩 조회한다.
  List<Map<String, Object>> selectAllCloneAccessViewersForOwner(@Param("ownerEmail") String ownerEmail, @Param("limit") int limit, @Param("offset") int offset);
}
