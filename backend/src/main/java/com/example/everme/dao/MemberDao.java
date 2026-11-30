package com.example.everme.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.example.everme.entity.Member;

@Mapper
public interface MemberDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 실제 회원을 등록한다.
  int insert(Member member);

  // 사용자를 생성한다.
  void insertLabMember(@Param("email") String email, @Param("name") String name, @Param("persona") String persona);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 기존 프로필 버전이 일치할 때만 버전을 1 증가시킨다.
  int updateProfileVersion(@Param("email") String email, @Param("profileVersion") long profileVersion);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 이메일로 활성 회원의 인증 정보를 조회한다.
  Member selectMemberByEmail(@Param("email") String email);

  // 사용자 한 명의 기본 정보와 인물 설정·프로필 버전을 조회한다.
  Map<String, Object> selectMember(@Param("email") String email);

  // 사용자 행을 FOR UPDATE로 잠그고 기본 정보를 조회한다.
  Map<String, Object> selectMemberForUpdate(@Param("email") String email);

  // 지정한 테이블·컬럼에 연결된 시퀀스의 다음 값을 조회한다.
  Long selectNextSerialValue(@Param("schemaName") String schemaName, @Param("tableName") String tableName, @Param("columnName") String columnName);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자 목록의 ID·이름·프로필 버전·생성 시각을 조회한다.
  List<Map<String, Object>> selectAllMembers();
}
