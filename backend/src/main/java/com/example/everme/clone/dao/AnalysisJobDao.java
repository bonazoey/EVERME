package com.example.everme.clone.dao;

import com.example.everme.clone.entity.AnalysisJobs;
import com.example.everme.clone.entity.AnalysisJobItems;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

// 분석·평가 작업의 입력, 진행 상태, 결과를 DB에 저장하고 조회한다.
@Mapper
public interface AnalysisJobDao {
    // insert
    // 분석·평가 작업을 등록하고 생성된 작업 ID를 반환한다.
    Long insertJob(@Param("ownerEmail") String ownerEmail, @Param("analysisTotal") int analysisTotal, @Param("assessmentTotal") int assessmentTotal, @Param("remainder") int remainder);
    // 분석할 대화 원문과 구간 정보를 저장한다.
    void insertAnalysisItem(@Param("jobId") Long jobId, @Param("ordinal") int ordinal, @Param("payload") String payload);
    // 평가에 사용할 당시 프로필과 입력 정보를 저장한다.
    void insertAssessmentItem(@Param("jobId") Long jobId, @Param("ordinal") int ordinal, @Param("snapshot") String snapshot);

    // update
    // 실패한 항목을 대기 상태로 되돌린다. 저장된 AI 결과는 유지한다.
    void updateResume(@Param("jobId") Long jobId);
    // 실행 권한이 없거나 만료된 분석 작업의 토큰을 등록하고 유효 시간을 설정한다.
    int updateClaimAnalysis(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 실행 권한이 없거나 만료된 평가 작업의 토큰을 등록하고 유효 시간을 설정한다.
    int updateClaimAssessment(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 토큰이 일치하는 분석·평가 작업의 실행 권한을 연장한다.
    void updateHeartbeat(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 토큰이 일치하는 분석·평가 작업의 실행 권한을 해제한다.
    void updateRelease(@Param("jobId") Long jobId, @Param("token") UUID token);
    // 재시도할 때 재사용할 수 있도록 AI 분석 결과를 저장한다.
    void updateAnalysisResult(@Param("id") Long id, @Param("result") String result);
    // 분석 항목의 처리 상태와 사유를 저장한다.
    void updateAnalysisStatus(@Param("id") Long id, @Param("status") String status, @Param("reason") String reason);
    // 원문이 바뀌어 다시 계획해야 하는 남은 분석 항목을 건너뛴 상태로 바꾼다.
    void updateRemainingSkipped(@Param("jobId") Long jobId);
    // 평가 항목의 처리 상태와 사유를 저장하고 작업의 변경 버전을 올린다.
    void updateAssessmentStatus(@Param("id") Long id, @Param("status") String status, @Param("reason") String reason);
    // 다음 평가에 포함할 누적 대화 쌍 수를 갱신한다.
    void updateRemainder(@Param("jobId") Long jobId, @Param("remainder") int remainder);
    // 전체 작업을 실패 상태로 바꾼다.
    void updateFailed(@Param("jobId") Long jobId);
    // 대기 중이거나 실패한 항목이 없으면 실행 중인 작업을 완료 상태로 바꾼다.
    int updateCompleted(@Param("jobId") Long jobId);

    // select
    // 해당 회원의 행을 잠가 같은 회원의 작업 등록과 프로필 반영이 겹치지 않게 한다. (트랜잭션)
    String selectOwnerForUpdate(@Param("ownerEmail") String ownerEmail);
    // 작업 행을 잠그고 실행 권한 토큰과 만료 여부를 함께 조회한다.
    Map<String, Object> selectJobForUpdate(@Param("jobId") Long jobId);
    // 회원의 미완료 작업을 조회한다. DB 제약조건으로 회원당 최대 한 개다.
    AnalysisJobs selectIncompleteJob(@Param("ownerEmail") String ownerEmail);
    // 회원이 가장 최근에 등록한 작업을 조회한다.
    AnalysisJobs selectLatestJob(@Param("ownerEmail") String ownerEmail);
    // 작업 ID와 소유자 이메일이 모두 일치하는 작업을 조회한다.
    Map<String, Object> selectJob(@Param("jobId") Long jobId, @Param("ownerEmail") String ownerEmail);
    // 진행률 계산에 필요한 분석·평가 항목 수를 상태별로 조회한다.
    Map<String, Object> selectCounts(@Param("jobId") Long jobId);
    // 평가 항목에 연결된 클론 평가 결과의 ID를 조회한다.
    Long selectAssessmentId(@Param("id") Long id);

    // selectAll
    // 대기 중이거나 실패한 분석 항목을 등록 순서대로 조회한다.
    List<AnalysisJobItems> selectAllAnalysisItems(@Param("jobId") Long jobId);
    // 대기 중이거나 실패한 평가 항목을 등록 순서대로 조회한다.
    List<AnalysisJobItems> selectAllAssessmentItems(@Param("jobId") Long jobId);
}
