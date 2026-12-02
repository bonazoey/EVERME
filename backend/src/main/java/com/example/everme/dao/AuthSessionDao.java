package com.example.everme.dao;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AuthSessionDao {
  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 브라우저 식별자와 새 로그인 세션을 등록한다.
  int insertSession(@Param("id") UUID id, @Param("email") String email, @Param("userAgent") String userAgent, @Param("ipAddress") String ipAddress, @Param("expiresAt") OffsetDateTime expiresAt, @Param("deviceId") UUID deviceId);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 같은 회원·브라우저의 종료되지 않은 세션을 모두 종료한다.
  int updateRevokeDeviceSessions(@Param("email") String email, @Param("deviceId") UUID deviceId);

  // 논리 삭제: 본인의 지정 세션을 종료한다.
  int revoke(@Param("id") UUID id, @Param("email") String email);

  // 논리 삭제: 본인의 모든 로그인 세션을 종료한다.
  int revokeAll(@Param("email") String email);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 회원 행을 잠가 동일 브라우저의 동시 로그인 세션 교체를 직렬화한다.
  String selectMemberEmailForUpdate(@Param("email") String email);

  // 세션과 회원이 모두 활성 상태인지 확인한다.
  boolean isActive(@Param("id") UUID id, @Param("email") String email);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 만료되거나 종료되지 않은 본인의 세션을 조회한다.
  List<Map<String, Object>> selectAllActive(@Param("email") String email);
}
