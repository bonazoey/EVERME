package com.example.everme.lab.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile("clone-lab")
public interface LabRunDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 실행 상태 JSON을 runs 컬럼과 부가 상태로 나누어 등록하거나 갱신한다.
  void insertRunState(@Param("cloneOwnerId") Long cloneOwnerId, @Param("state") String state);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자의 최신 실행이 완료 상태이면 최종 결과 JSON을 저장한다.
  void updateRunResult(@Param("cloneOwnerId") Long cloneOwnerId, @Param("result") String result);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자의 최신 자동 실행 상태와 진행 수·사용량을 JSON 문자열로 조회한다.
  String selectLatestRun(@Param("cloneOwnerId") Long cloneOwnerId);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 서버 재시작 시 복구할 running·stopping 실행의 소유자 ID를 조회한다.
  List<Long> selectAllInterruptedUsers();
}
