package com.example.everme.conversation.dao;

import java.util.List;
import com.example.everme.conversation.entity.Context;
import com.example.everme.conversation.entity.ContextSummaries;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ContextDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 세션 원문에서 아직 요약되지 않은 메시지를 중복 없이 context에 보존한다.
  void insertContextMessages(@Param("sessionId") Long sessionId);

  // 대화 20쌍을 요약한다. 이미 저장된 구간은 중복 삽입하지 않는다.
  int insertContextSummary(@Param("sessionId") Long sessionId, @Param("segmentNo") int segmentNo, @Param("startMessageId") Long startMessageId, @Param("endMessageId") Long endMessageId, @Param("content") String content);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 최근 20쌍의 문맥만 활성화하고 이전 문맥은 비활성화한다.
  void updateContextWindow(@Param("sessionId") Long sessionId);

  // 논리 삭제: 삭제된 대화방의 모든 문맥을 비활성화한다.
  void deleteSessionContext(@Param("sessionId") Long sessionId);

  // 물리 삭제: 요약 저장이 완료된 비활성 문맥 메시지를 삭제한다.
  void deleteSummarizedContext(@Param("sessionId") Long sessionId);

  // 물리 삭제: 완료 구간 수를 초과해 이전 정책에서 미리 생성된 요약을 삭제한다.
  void deletePrematureSummaries(@Param("sessionId") Long sessionId, @Param("completedBlocks") int completedBlocks);

  // 물리 삭제: 세션별 최신 요약 5개를 제외한 오래된 요약을 삭제한다.
  void deleteOldContextSummaries(@Param("sessionId") Long sessionId);

  // 물리 삭제: 메시지 삭제로 무효화된 세션의 파생 요약만 제거한다. 원문은 보존한다.
  void deleteSessionSummaries(@Param("sessionId") Long sessionId);

  // 수정된 사용자 발언과 재생성한 AI 답변을 문맥에 함께 반영한다.
  void updateOwnerMessageContext(@Param("messageId") Long messageId, @Param("userText") String userText, @Param("assistantText") String assistantText);

  // 논리 삭제: 원문은 보존하고 해당 발언의 문맥만 비활성화한다.
  void deleteMessageContext(@Param("messageId") Long messageId);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 세션의 활성 문맥을 대화 쌍 순서대로, 같은 쌍에서는 USER를 먼저 조회한다.
  List<Context> selectAllActiveContext(@Param("sessionId") Long sessionId);

  // 세션에 저장된 요약을 구간 순서대로 조회한다.
  List<ContextSummaries> selectAllContextSummaries(@Param("sessionId") Long sessionId);
}
