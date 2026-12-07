package com.example.everme.clone.dao;

import com.example.everme.clone.entity.ProfileEmotion;
import com.example.everme.clone.entity.ProfileValues;
import com.example.everme.clone.entity.ProfileInterests;
import com.example.everme.clone.entity.ProfileDecision;
import com.example.everme.clone.entity.ProfileHabits;
import com.example.everme.clone.entity.ProfileRelations;
import com.example.everme.clone.entity.ProfileExpression;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.clone.entity.CloneAssessmentDomains;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProfileDao {

    // ------------------------------------------------------------------------------------------------------------------
    // insert
    // ------------------------------------------------------------------------------------------------------------------

    // 완료된 대시보드 평가와 입력 스냅샷을 저장하고 생성 ID를 돌려받는다.
    void insertCloneAssessment(@Param("assessment") CloneAssessments assessment);

    // 완료된 평가의 분류별 충분성 판정과 근거를 저장한다.
    void insertCloneAssessmentDomain(@Param("domain") CloneAssessmentDomains domain);

    // ProfileEmotion 테이블에 사용자 초기 행을 생성한다.
    void insertProfileEmotionRow(@Param("email") String email);

    // ProfileValues 테이블에 사용자 초기 행을 생성한다.
    void insertProfileValuesRow(@Param("email") String email);

    // ProfileInterests 테이블에 사용자 초기 행을 생성한다.
    void insertProfileInterestsRow(@Param("email") String email);

    // ProfileDecision 테이블에 사용자 초기 행을 생성한다.
    void insertProfileDecisionRow(@Param("email") String email);

    // ProfileHabits 테이블에 사용자 초기 행을 생성한다.
    void insertProfileHabitsRow(@Param("email") String email);

    // ProfileRelations 테이블에 사용자 초기 행을 생성한다.
    void insertProfileRelationsRow(@Param("email") String email);

    // ProfileExpression 테이블에 사용자 초기 행을 생성한다.
    void insertProfileExpressionRow(@Param("email") String email);

    // ------------------------------------------------------------------------------------------------------------------
    // update
    // ------------------------------------------------------------------------------------------------------------------

    // ProfileEmotion 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileEmotionRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileValues 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileValuesRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileInterests 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileInterestsRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileDecision 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileDecisionRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileHabits 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileHabitsRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileRelations 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileRelationsRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ProfileExpression 테이블의 점수와 근거 메타데이터를 갱신한다.
    void updateProfileExpressionRow(@Param("email") String email, @Param("scores") Map<String, Object> scores,
            @Param("metadata") Map<String, Object> metadata);

    // ------------------------------------------------------------------------------------------------------------------
    // select
    // ------------------------------------------------------------------------------------------------------------------

    // 회원의 최신 완료된 평가 한 건을 Entity로 조회한다.
    CloneAssessments selectLatestCloneAssessment(@Param("email") String email);

    // 회원의 완료된 충분성 평가 이력 수를 조회한다.
    long selectCompletedAssessmentCount(@Param("email") String email);

    // ProfileEmotion 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileEmotion selectProfileEmotionRow(@Param("email") String email);

    // ProfileValues 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileValues selectProfileValuesRow(@Param("email") String email);

    // ProfileInterests 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileInterests selectProfileInterestsRow(@Param("email") String email);

    // ProfileDecision 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileDecision selectProfileDecisionRow(@Param("email") String email);

    // ProfileHabits 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileHabits selectProfileHabitsRow(@Param("email") String email);

    // ProfileRelations 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileRelations selectProfileRelationsRow(@Param("email") String email);

    // ProfileExpression 테이블의 사용자 프로필을 Entity로 조회한다.
    ProfileExpression selectProfileExpressionRow(@Param("email") String email);

    // ------------------------------------------------------------------------------------------------------------------
    // selectAll
    // ------------------------------------------------------------------------------------------------------------------

    // 선택한 충분성 평가의 분류별 결과를 Entity 목록으로 조회한다.
    List<CloneAssessmentDomains> selectAllCloneAssessmentDomains(@Param("assessmentId") Long assessmentId);
}
