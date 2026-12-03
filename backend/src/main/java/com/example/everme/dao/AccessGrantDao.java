package com.example.everme.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

// 초대 수락으로 부여된 클론 이용 권한(access_grants)과 소유자의 정보이용자 그룹을 조회한다.
@Mapper
@Profile("!clone-lab")
public interface AccessGrantDao {

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자의 이용 중(active) 권한 한 건의 최대 접근 등급을 바꾼다. 그룹 접근 범위를 넘으면 바꾸지 않는다. 바뀐 행 수를 반환한다.
  int updateAccessGrantLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel);

  // 소유자의 삭제되지 않은 그룹 한 건의 접근 범위를 바꾼다. 바뀐 행 수를 반환한다.
  int updateViewerGroupLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel);

  // 그룹 접근 범위를 넘는 그룹원의 이용 중 권한만 그룹 범위로 낮춘다. 바뀐 행 수를 반환한다.
  int updateAccessGrantLevelsOverGroup(@Param("groupId") Long groupId, @Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 소유자의 이용 중 권한 한 건을 revoked로 바꿔 클론 이용을 막는다(행은 보존). 바뀐 행 수를 반환한다.
  int deleteAccessGrant(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자·이용자 쌍의 활성 권한 등급을 조회한다. 권한이 없거나 철회됐으면 null이다.
  Integer selectActiveLevel(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail);

  // 소유자의 권한 한 건이 속한 그룹의 접근 범위를 조회한다. 그룹이 없거나 삭제됐으면 null이다.
  Integer selectAccessGrantGroupLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);

  // 이용자가 현재 이용할 수 있는 클론(활성 권한·활성 소유자)을 최근 부여순으로 조회한다.
  List<Map<String, Object>> selectAvailableClones(@Param("viewerEmail") String viewerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자의 정보이용자를 이메일당 한 행으로 조회한다. 활성 권한을 우선하고, 없으면 초대 중 최근 것을 보여준다. 삭제(철회)한 이용자는 뺀다.
  List<Map<String, Object>> selectAllMembersForOwner(@Param("ownerEmail") String ownerEmail);

  // 소유자가 만든 정보이용자 그룹 중 삭제되지 않은 것을 생성순으로 조회한다.
  List<Map<String, Object>> selectAllGroupsForOwner(@Param("ownerEmail") String ownerEmail);
}
