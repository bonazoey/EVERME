package com.example.everme.lab.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile("clone-lab")
public interface LabProfileDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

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
  // select
  // ------------------------------------------------------------------------------------------------------------------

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
}
