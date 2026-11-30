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
  void insertProfileEmotionRow(@Param("memberEmail") String memberEmail);

  // ProfileValues 테이블에 사용자 초기 행을 생성한다.
  void insertProfileValuesRow(@Param("memberEmail") String memberEmail);

  // ProfileInterests 테이블에 사용자 초기 행을 생성한다.
  void insertProfileInterestsRow(@Param("memberEmail") String memberEmail);

  // ProfileDecision 테이블에 사용자 초기 행을 생성한다.
  void insertProfileDecisionRow(@Param("memberEmail") String memberEmail);

  // ProfileHabits 테이블에 사용자 초기 행을 생성한다.
  void insertProfileHabitsRow(@Param("memberEmail") String memberEmail);

  // ProfileRelations 테이블에 사용자 초기 행을 생성한다.
  void insertProfileRelationsRow(@Param("memberEmail") String memberEmail);

  // ProfileExpression 테이블에 사용자 초기 행을 생성한다.
  void insertProfileExpressionRow(@Param("memberEmail") String memberEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // ProfileEmotion 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileEmotionRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileValues 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileValuesRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileInterests 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileInterestsRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileDecision 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileDecisionRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileHabits 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileHabitsRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileRelations 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileRelationsRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ProfileExpression 테이블의 점수와 근거 메타데이터를 갱신한다.
  void updateProfileExpressionRow(@Param("memberEmail") String memberEmail, @Param("scores") Map<String, Object> scores, @Param("metadata") String metadata);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // ProfileEmotion 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileEmotionRow(@Param("memberEmail") String memberEmail);

  // ProfileValues 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileValuesRow(@Param("memberEmail") String memberEmail);

  // ProfileInterests 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileInterestsRow(@Param("memberEmail") String memberEmail);

  // ProfileDecision 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileDecisionRow(@Param("memberEmail") String memberEmail);

  // ProfileHabits 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileHabitsRow(@Param("memberEmail") String memberEmail);

  // ProfileRelations 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileRelationsRow(@Param("memberEmail") String memberEmail);

  // ProfileExpression 테이블의 사용자 프로필을 JSON 문자열로 조회한다.
  String selectProfileExpressionRow(@Param("memberEmail") String memberEmail);
}
