package com.example.everme.lab.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile("clone-lab")
public interface LabDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------
  
  // 세션 원문에서 아직 요약되지 않은 메시지를 중복 없이 ChatMemory에 보존한다.
  void insertContextMessages(@Param("sessionId") Long sessionId);

  // 대화 20쌍을 요약한다. 이미 저장된 구간은 중복 삽입하지 않는다.
  int insertContextSummary(@Param("sessionId") Long sessionId, @Param("segmentNo") int segmentNo, @Param("startMessageId") Long startMessageId, @Param("endMessageId") Long endMessageId, @Param("content") String content);

  // 사용자를 생성한다.
  void insertUser(@Param("id") Long id, @Param("name") String name, @Param("persona") String persona);

  // 실행 상태 JSON을 runs 컬럼과 부가 상태로 나누어 등록하거나 갱신한다.
  void insertRunState(@Param("cloneOwnerId") Long cloneOwnerId, @Param("state") String state);

  // 사용자와 주제를 지정해 소유자 대화 세션을 생성한다.
  void insertOwnerSession(@Param("sessionId") Long sessionId, @Param("ownerId") Long ownerId, @Param("topic") String topic);

  // 소유자와 정보이용자를 지정해 대변인 대화 세션을 생성한다.
  void insertViewerSession(@Param("sessionId") Long sessionId, @Param("ownerId") Long ownerId, @Param("viewerId") Long viewerId, @Param("analysis") String analysis);

  // 원문·임베딩·메타데이터·상태를 session_messages에 등록한다.
  void insertSessionMessage(@Param("id") Long id, @Param("content") String content, @Param("embedding") String embedding, @Param("metadata") String metadata, @Param("status") String status);

  // 저장·임베딩이 완료된 소유자 원문을 중복 없이 장기기억으로 복사한다.
  int insertArchivedMemory(@Param("id") Long id);

  // ProfileEmotion 테이블에 사용자 초기 행을 생성한다.
  void insertProfileEmotionRow(@Param("userId") Long userId);

  // ProfileValues 테이블에 사용자 초기 행을 생성한다.
  void insertProfileValuesRow(@Param("userId") Long userId);

  // ProfileInterests 테이블에 사용자 초기 행을 생성한다.
  void insertProfileInterestsRow(@Param("userId") Long userId);

  // ProfileDecision 테이블에 사용자 초기 행을 생성한다.
  void insertProfileDecisionRow(@Param("userId") Long userId);

  // ProfileHabits 테이블에 사용자 초기 행을 생성한다.
  void insertProfileHabitsRow(@Param("userId") Long userId);

  // ProfileRelations 테이블에 사용자 초기 행을 생성한다.
  void insertProfileRelationsRow(@Param("userId") Long userId);

  // ProfileExpression 테이블에 사용자 초기 행을 생성한다.
  void insertProfileExpressionRow(@Param("userId") Long userId);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 기존 프로필 버전이 일치할 때만 버전을 1 증가시킨다.
  int updateProfileVersion(@Param("id") Long id, @Param("profileVersion") long profileVersion);

  // 소유자의 최신 실행이 완료 상태이면 최종 결과 JSON을 저장한다.
  void updateRunResult(@Param("cloneOwnerId") Long cloneOwnerId, @Param("result") String result);

  // 세션의 분석 초안과 부가 정보를 analysis JSON에 갱신한다.
  int updateSessionAnalysis(@Param("sessionId") Long sessionId, @Param("analysis") String analysis);

  // 세션의 대화 주제를 갱신한다.
  void updateSessionTopic(@Param("sessionId") Long sessionId, @Param("topic") String topic);

  // 대화 원문 한 건의 임베딩 벡터를 갱신한다.
  void updateMessageEmbedding(@Param("id") Long id, @Param("embedding") String embedding);

  // 세션의 분석 대기 원문을 분석 완료 상태로 변경한다.
  void updateMessagesAnalyzed(@Param("sessionId") Long sessionId);

  // 분석 초안이 무효화된 세션의 분석 완료 원문을 대기 상태로 되돌린다.
  void updateMessagesPending(@Param("sessionId") Long sessionId);

  // 지정한 대화 원문 한 건의 처리 상태를 변경한다.
  void updateMessageStatus(@Param("id") Long id, @Param("status") String status);

  // ProfileEmotion 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileEmotionRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileValues 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileValuesRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileInterests 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileInterestsRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileDecision 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileDecisionRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileHabits 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileHabitsRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileRelations 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileRelationsRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);
  
  // ProfileExpression 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileExpressionRow(@Param("userId") Long userId, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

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
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자 한 명의 기본 정보와 인물 설정·프로필 버전을 조회한다.
  Map<String, Object> selectUser(@Param("id") Long id);

  // 사용자 행을 FOR UPDATE로 잠그고 기본 정보를 조회한다.
  Map<String, Object> selectUserForUpdate(@Param("id") Long id);

  // 사용자의 최신 자동 실행 상태와 진행 수·사용량을 JSON 문자열로 조회한다.
  String selectLatestRun(@Param("cloneOwnerId") Long cloneOwnerId);

  // 지정한 테이블·컬럼에 연결된 시퀀스의 다음 값을 조회한다.
  Long selectNextSerialValue(@Param("tableName") String tableName, @Param("columnName") String columnName);

  // 사용자 소유 여부와 대화 종류를 조건으로 세션 한 건을 조회한다.
  Map<String, Object> selectOwnerSession(@Param("ownerId") Long ownerId, @Param("sessionId") Long sessionId);

  // 세션 행을 잠그고 참여자·문맥 키·분석 정보를 조회한다.
  Map<String, Object> selectSessionForUpdate(@Param("sessionId") Long sessionId);

  // 세션의 소유자 ID를 조회한다.
  Long selectSessionOwner(@Param("sessionId") Long sessionId);

  // 잠금 없이 세션의 소유자·정보이용자·대화 종류를 조회한다.
  Map<String, Object> selectSessionParticipants(@Param("sessionId") Long sessionId);

  // 지정한 소유자·정보이용자 조합의 최신 대변인 대화 세션을 조회한다.
  Map<String, Object> selectCurrentViewerSession(@Param("ownerId") Long ownerId, @Param("viewerId") Long viewerId);

  // 원문이 프로필 반영 완료 상태이고 임베딩이 존재하는지 확인한다.
  boolean selectArchiveReady(@Param("id") Long id);

  // ProfileEmotion 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileEmotionRow(@Param("userId") Long userId);

  // ProfileValues 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileValuesRow(@Param("userId") Long userId);

  // ProfileInterests 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileInterestsRow(@Param("userId") Long userId);

  // ProfileDecision 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileDecisionRow(@Param("userId") Long userId);

  // ProfileHabits 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileHabitsRow(@Param("userId") Long userId);

  // ProfileRelations 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileRelationsRow(@Param("userId") Long userId);

  // ProfileExpression 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileExpressionRow(@Param("userId") Long userId);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 세션의 모든 질문·답변 원문을 대화 순번대로 조회한다.
  List<Map<String, Object>> selectAllSessionPairs(@Param("sessionId") Long sessionId);

  // 세션에 저장된 요약을 구간 순서대로 조회한다.
  List<Map<String, Object>> selectAllContextSummaries(@Param("sessionId") Long sessionId);

  // 사용자 목록의 ID·이름·프로필 버전·생성 시각을 조회한다.
  List<Map<String, Object>> selectAllUsers();

  // 서버 재시작 시 복구할 running·stopping 실행의 소유자 ID를 조회한다.
  List<Long> selectAllInterruptedUsers();

  // 소유자의 대화 세션 목록을 최신순으로 조회한다.
  List<Map<String, Object>> selectAllOwnerSessions(@Param("ownerId") Long ownerId);

  // 중복 반영 방지를 위해 이미 프로필에 반영된 사용자 발언을 조회한다.
  List<Map<String, Object>> selectAllSavedSources(@Param("ownerId") Long ownerId);

  // 소유자·정보이용자·세션 범위를 확인해 대변인 대화 이력을 조회한다.
  List<Map<String, Object>> selectAllViewerMessages(@Param("ownerId") Long ownerId, @Param("viewerId") Long viewerId, @Param("sessionId") Long sessionId);

  // 현재 정보이용자 세션에서 임베딩이 없는 원문을 최대 32쌍 조회한다.
  List<Map<String, Object>> selectAllViewerMessagesWithoutEmbedding(@Param("ownerId") Long ownerId, @Param("viewerId") Long viewerId, @Param("sessionId") Long sessionId);

  // 세션의 전체 대화 원문과 상태를 증가 순번대로 조회한다.
  List<Map<String, Object>> selectAllSessionMessages(@Param("sessionId") Long sessionId);

  // 소유자의 전체 사용자 대화에서 최신 100쌍을 선정해 순서대로 조회한다.
  List<Map<String, Object>> selectAllRecentOwnerMessages(@Param("ownerId") Long ownerId);

  // 소유자 대화 중 임베딩 보완이 필요한 원문을 조회한다.
  List<Map<String, Object>> selectAllOwnerMessagesWithoutEmbedding(@Param("ownerId") Long ownerId);

  // 소유자 대화 중 최신 100쌍을 벗어난 원문 ID를 조회한다.
  List<Map<String, Object>> selectAllOverflowMessages(@Param("ownerId") Long ownerId);

  // 소유자의 장기기억 전체를 생성 시각과 ID 순으로 조회한다.
  List<Map<String, Object>> selectAllMemories(@Param("ownerId") Long ownerId);

}
