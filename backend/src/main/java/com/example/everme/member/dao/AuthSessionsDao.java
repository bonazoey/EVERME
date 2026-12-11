package com.example.everme.member.dao;

import com.example.everme.member.entity.AuthSessions;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AuthSessionsDao {
  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 브라우저 식별자와 새 로그인 세션을 등록한다.
  int insertSession(@Param("session") AuthSessions session);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 같은 회원·브라우저의 종료되지 않은 세션을 모두 종료한다.
  int updateRevokeDeviceSessions(@Param("email") String email, @Param("deviceId") UUID deviceId);

  // 논리 삭제: 본인의 지정 세션을 종료한다.
  int deleteSession(@Param("id") UUID id, @Param("email") String email);

  // 논리 삭제: 본인의 모든 로그인 세션을 종료한다.
  int deleteAllSessions(@Param("email") String email);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 회원 행을 잠가 동일 브라우저의 동시 로그인 세션 교체를 직렬화한다.
  String selectMemberEmailForUpdate(@Param("email") String email);

  // 세션과 회원이 모두 활성 상태인지 확인한다.
  boolean selectSessionActive(@Param("id") UUID id, @Param("email") String email);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 만료되거나 종료되지 않은 본인의 세션을 조회한다.
  List<AuthSessions> selectAllActiveSessions(@Param("email") String email);
}
