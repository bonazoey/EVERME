package com.example.everme.lab.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile("clone-lab")
public interface LabContextDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 세션 원문에서 아직 요약되지 않은 메시지를 중복 없이 ChatMemory에 보존한다.
  void insertContextMessages(@Param("sessionId") Long sessionId);

  // 대화 20쌍을 요약한다. 이미 저장된 구간은 중복 삽입하지 않는다.
  int insertContextSummary(@Param("sessionId") Long sessionId, @Param("segmentNo") int segmentNo, @Param("startMessageId") Long startMessageId, @Param("endMessageId") Long endMessageId, @Param("content") String content);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 최근 20쌍의 문맥만 활성화하고 이전 문맥은 비활성화한다.
  void updateContextWindow(@Param("sessionId") Long sessionId);

  // 물리 삭제: 요약 저장이 완료된 비활성 문맥 메시지를 삭제한다.
  void deleteSummarizedContext(@Param("sessionId") Long sessionId);

  // 물리 삭제: 완료 구간 수를 초과해 이전 정책에서 미리 생성된 요약을 삭제한다.
  void deletePrematureSummaries(@Param("sessionId") Long sessionId, @Param("completedBlocks") int completedBlocks);

  // 물리 삭제: 세션별 최신 요약 5개를 제외한 오래된 요약을 삭제한다.
  void deleteOldContextSummaries(@Param("sessionId") Long sessionId);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 세션에 저장된 요약을 구간 순서대로 조회한다.
  List<Map<String, Object>> selectAllContextSummaries(@Param("sessionId") Long sessionId);
}
