package com.example.everme.clone.dao;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// 영속 분석 작업과 두 실행 레인의 체크포인트를 관리한다.
@Mapper
public interface AnalysisJobDao {
    // insert
    // 새 작업을 등록하고 ID를 반환한다.
    Long insertJob(@Param("ownerEmail") String ownerEmail, @Param("analysisTotal") int analysisTotal, @Param("assessmentTotal") int assessmentTotal, @Param("remainder") int remainder);
    // 분석 구간의 원문 스냅샷을 저장한다.
    void insertAnalysisItem(@Param("jobId") Long jobId, @Param("ordinal") int ordinal, @Param("payload") String payload);
    // 평가 시점의 입력 전체를 저장한다.
    void insertAssessmentItem(@Param("jobId") Long jobId, @Param("ordinal") int ordinal, @Param("snapshot") String snapshot);

    // update
    // 실패 항목을 재개한다. 이미 저장된 모델 결과는 보존한다.
    void updateResume(@Param("jobId") Long jobId);
    // 자동 분석의 후속 실행 요청을 기록한다.
    void updateFollowUp(@Param("jobId") Long jobId);
    // 분석 레인의 만료된 임대를 획득한다.
    int updateClaimAnalysis(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 평가 레인의 만료된 임대를 획득한다.
    int updateClaimAssessment(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 실행 중인 두 레인의 임대를 연장한다.
    void updateHeartbeat(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 자신의 임대만 해제한다.
    void updateRelease(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 모델 결과를 체크포인트로 보관한다.
    void updateAnalysisResult(@Param("id") Long id, @Param("result") String result);
    // 분석 항목 처리 결과를 저장한다.
    void updateAnalysisStatus(@Param("id") Long id, @Param("status") String status, @Param("reason") String reason);
    // 원문 변경으로 경계가 달라지면 남은 고정 계획을 정산하고 다음 refresh에서 다시 계획한다.
    void updateRemainingSkipped(@Param("jobId") Long jobId);
    // 평가 항목 처리 결과를 저장한다.
    void updateAssessmentStatus(@Param("id") Long id, @Param("status") String status, @Param("reason") String reason);
    // 평가 경계까지 누적된 원문 수를 갱신한다.
    void updateRemainder(@Param("jobId") Long jobId, @Param("remainder") int remainder);
    // 실패 상태를 기록한다.
    void updateFailed(@Param("jobId") Long jobId);
    // 모든 항목이 정산된 작업만 완료한다.
    int updateCompleted(@Param("jobId") Long jobId);

    // select
    // 스키마 적용 여부를 확인한다.
    boolean selectJobSchemaReady();
    // 회원 행을 잠가 중복 등록과 프로필 반영을 직렬화한다.
    String selectOwnerForUpdate(@Param("ownerEmail") String ownerEmail);
    // 작업 행을 잠그고 임대 토큰을 확인한다.
    Map<String, Object> selectJobForUpdate(@Param("jobId") Long jobId);
    // 회원의 활성 작업을 조회한다.
    Map<String, Object> selectActiveJob(@Param("ownerEmail") String ownerEmail);
    // 회원의 최근 작업을 조회한다.
    Map<String, Object> selectLatestJob(@Param("ownerEmail") String ownerEmail);
    // 소유자가 일치하는 작업만 조회한다.
    Map<String, Object> selectJob(@Param("jobId") Long jobId, @Param("ownerEmail") String ownerEmail);
    // 항목 상태별 수를 조회한다.
    Map<String, Object> selectCounts(@Param("jobId") Long jobId);
    // 평가 항목에 대응하는 저장 결과를 조회한다.
    Long selectAssessmentId(@Param("id") Long id);

    // selectAll
    // 재시작 복구를 포함한 실행 가능 작업을 조회한다.
    List<Map<String, Object>> selectAllRunning();
    // 아직 반영하지 않은 분석 항목을 순서대로 조회한다.
    List<Map<String, Object>> selectAllAnalysisItems(@Param("jobId") Long jobId);
    // 아직 완료하지 않은 평가 항목을 순서대로 조회한다.
    List<Map<String, Object>> selectAllAssessmentItems(@Param("jobId") Long jobId);
}
