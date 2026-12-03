package com.example.everme.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

// 초대(invitations)와 초대 수락으로 생기는 이용 권한(access_grants)을 다룬다.
@Mapper
@Profile("!clone-lab")
public interface InvitationDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 만료 기한을 지정해 대기 중 초대를 만들고 생성된 ID를 반환한다.
  Long insertInvitation(@Param("ownerEmail") String ownerEmail, @Param("inviteeEmail") String inviteeEmail,
      @Param("groupId") Long groupId, @Param("maxAccessLevel") int maxAccessLevel, @Param("validDays") int validDays);

  // 소유자·이용자 한 쌍의 권한을 활성화한다. 철회된 권한이 있으면 같은 행을 다시 활성화한다.
  void upsertActiveGrant(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail,
      @Param("groupId") Long groupId, @Param("maxAccessLevel") int maxAccessLevel);

  // ------------------------------------------------------------------------------------------------------------------
  // update
  // ------------------------------------------------------------------------------------------------------------------

  // 기한이 지난 소유자·수신자 쌍의 대기 중 초대를 expired로 정리한다.
  int expireOverdueForPair(@Param("ownerEmail") String ownerEmail, @Param("inviteeEmail") String inviteeEmail);

  // 기한이 지난 수신자의 대기 중 초대를 expired로 정리한다.
  int expireOverdueForInvitee(@Param("inviteeEmail") String inviteeEmail);

  // 대기 중 초대를 수락·거절 상태로 바꾸고 응답 시각을 기록한다.
  int updateInvitationResponse(@Param("invitationId") Long invitationId, @Param("status") String status);

  // 소유자의 기한 내 대기 중 초대 한 건의 최대 접근 등급을 바꾼다. 바뀐 행 수를 반환한다.
  int updateInvitationLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel);

  // 그룹 접근 범위를 넘는 그룹 초대(응답 대기)만 그룹 범위로 낮춘다. 바뀐 행 수를 반환한다.
  int updateInvitationLevelsOverGroup(@Param("groupId") Long groupId, @Param("ownerEmail") String ownerEmail, @Param("maxAccessLevel") int maxAccessLevel);

  // 기한 내 대기 초대 한 건을 그룹으로 옮긴다(groupId가 null이면 그룹에서 뺀다). 등급이 groupLevel을 넘으면 옮기지 않는다. 바뀐 행 수를 반환한다.
  int updateInvitationGroup(@Param("id") Long id, @Param("ownerEmail") String ownerEmail, @Param("groupId") Long groupId, @Param("groupLevel") Integer groupLevel);

  // 기한 내 대기 초대 한 건의 그룹과 등급을 함께 바꾼다(범위 확인은 호출하는 쪽에서 그룹 행을 잠그고 한다). 바뀐 행 수를 반환한다.
  int updateInvitationPlacement(@Param("id") Long id, @Param("ownerEmail") String ownerEmail, @Param("groupId") Long groupId, @Param("maxAccessLevel") int maxAccessLevel);

  // 그룹의 수락 전 초대(대기·만료·거절·취소)를 그룹 없는 초대로 바꾼다. 그룹 삭제에 쓴다. 바뀐 행 수를 반환한다.
  int updateInvitationsLeaveGroup(@Param("groupId") Long groupId, @Param("ownerEmail") String ownerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // delete (논리 삭제 / 물리 삭제)
  // ------------------------------------------------------------------------------------------------------------------

  // 논리 삭제: 소유자의 대기·만료·거절 초대 한 건을 cancelled로 바꿔 목록에서 제외한다(거절 시각은 지움). 바뀐 행 수를 반환한다.
  int deleteInvitation(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 화면 응답 형식으로 초대 한 건을 조회한다.
  Map<String, Object> selectInvitation(@Param("invitationId") Long invitationId);

  // 응답 처리를 위해 초대 행을 잠그고 조회한다.
  Map<String, Object> selectInvitationForUpdate(@Param("invitationId") Long invitationId);

  // 수신자가 받은 초대를 최신순으로 조회한다.
  List<Map<String, Object>> selectInvitationsForInvitee(@Param("inviteeEmail") String inviteeEmail);

  // 소유자·수신자 쌍의 대기 중 초대가 있는지 확인한다.
  boolean existsPendingInvitation(@Param("ownerEmail") String ownerEmail, @Param("inviteeEmail") String inviteeEmail);

  // 소유자·이용자 쌍의 활성 권한이 있는지 확인한다.
  boolean existsActiveGrant(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail);

  // 초대받은 이메일로 가입한 활성 회원이 있는지 확인한다(대소문자 무시).
  boolean existsActiveMember(@Param("email") String email);

  // 소유자의 삭제되지 않은 그룹의 접근 범위를 조회한다. 그룹이 없으면 null이다.
  Integer selectViewerGroupLevel(@Param("ownerEmail") String ownerEmail, @Param("groupId") Long groupId);

  // 소유자의 초대 한 건이 속한 그룹의 접근 범위를 조회한다. 그룹이 없거나 삭제됐으면 null이다.
  Integer selectInvitationGroupLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);

  // 소유자의 기한 내 대기 초대 한 건의 등급을 조회한다. 응답했거나 기한이 지났거나 없으면 null이다.
  Integer selectPendingInvitationLevel(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);
}
