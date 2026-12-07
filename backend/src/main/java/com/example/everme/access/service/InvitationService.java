package com.example.everme.access.service;

import com.example.everme.access.dao.InvitationDao;
import com.example.everme.exception.ApiException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 정보이용자 초대 발송·조회·수락·거절을 처리한다. 수락 시 같은 트랜잭션에서 이용 권한을 부여한다.
@Service
public class InvitationService {
  // 초대 유효기간(일)
  public static final int VALID_DAYS = 7;
  // 접근 등급 L1~L4
  public static final int MIN_LEVEL = 1;
  public static final int MAX_LEVEL = 4;

  private final InvitationDao invitations;
  private final TransactionTemplate tx;

  public InvitationService(InvitationDao invitations, TransactionTemplate tx) {
    this.invitations = invitations;
    this.tx = tx;
  }

  // 소유자가 이메일로 정보이용자를 초대한다.
  public Map<String, Object> sendInvitation(String ownerEmail, String inviteeEmail, Integer maxAccessLevel, Long groupId) {
    String invitee = normalizeEmail(inviteeEmail);
    if (invitee.isEmpty()) throw ApiException.badRequest("초대할 이메일을 입력해 주세요.");
    if (invitee.equals(normalizeEmail(ownerEmail))) throw ApiException.badRequest("본인은 초대할 수 없습니다.");
    if (maxAccessLevel == null || maxAccessLevel < MIN_LEVEL || maxAccessLevel > MAX_LEVEL) {
      throw ApiException.badRequest("접근 등급은 L1~L4 중에서 선택해 주세요.");
    }
    if (groupId != null) {
      Integer groupLevel = invitations.selectViewerGroupLevel(ownerEmail, groupId);
      if (groupLevel == null) throw new ApiException(404, "그룹을 찾을 수 없습니다.");
      // 그룹원은 그룹 접근 범위를 넘을 수 없다.
      if (maxAccessLevel > groupLevel) {
        throw ApiException.badRequest("그룹 접근 범위(L" + groupLevel + ")보다 높은 등급으로 초대할 수 없어요.");
      }
    }
    Long id;
    try {
      id = tx.execute(status -> {
        // 기한이 지난 초대를 먼저 정리해야 같은 사람을 다시 초대할 수 있다.
        invitations.updateExpiredInvitationsForPair(ownerEmail, invitee);
        // 이미 이용 중인 사람의 등급은 초대로 올리지 않고 별도 등급 변경으로 처리한다.
        if (invitations.existsActiveGrant(ownerEmail, invitee)) {
          throw ApiException.conflict("이미 내 클론을 이용 중인 사람이에요.");
        }
        if (invitations.existsPendingInvitation(ownerEmail, invitee)) {
          throw ApiException.conflict("이미 초대를 보낸 사람이에요. 응답을 기다려 주세요.");
        }
        return invitations.insertInvitation(ownerEmail, invitee, groupId, maxAccessLevel, VALID_DAYS);
      });
    } catch (DuplicateKeyException duplicate) {
      // 동시에 같은 초대를 보낸 경우 부분 UNIQUE 인덱스가 중복을 막는다.
      throw ApiException.conflict("이미 초대를 보낸 사람이에요. 응답을 기다려 주세요.");
    }
    Map<String, Object> result = buildInvitationResponse(invitations.selectInvitation(id));
    // 미가입 이메일도 초대는 저장하되, 오타 확인을 돕도록 가입 여부를 함께 알려준다.
    result.put("inviteeRegistered", invitations.existsActiveMember(invitee));
    return result;
  }

  // 로그인 회원이 받은 초대를 최신순으로 조회한다. 기한이 지난 대기 초대는 만료로 정리한다.
  public Map<String, Object> getReceivedInvitations(String viewerEmail) {
    String invitee = normalizeEmail(viewerEmail);
    invitations.updateExpiredInvitationsForInvitee(invitee);
    List<Object> items = invitations.selectAllInvitationsForInvitee(invitee).stream()
        .map(InvitationService::buildInvitationResponse)
        .map(Object.class::cast)
        .toList();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("items", items);
    return result;
  }

  // 받은 초대를 수락(ACCEPT)하거나 거절(REJECT)한다. 같은 응답을 반복하면 기존 결과를 돌려준다.
  public Map<String, Object> respondToInvitation(String viewerEmail, Long invitationId, String decision) {
    String target = switch (decision == null ? "" : decision.trim().toUpperCase(Locale.ROOT)) {
      case "ACCEPT", "ACCEPTED" -> "accepted";
      case "REJECT", "REJECTED" -> "rejected";
      default -> throw ApiException.badRequest("수락(ACCEPT) 또는 거절(REJECT)을 선택해 주세요.");
    };
    String viewer = normalizeEmail(viewerEmail);
    boolean expired = Boolean.TRUE.equals(tx.execute(status -> {
      Map<String, Object> row = invitations.selectInvitationForUpdate(invitationId);
      // 다른 사람의 초대는 존재 여부도 드러내지 않는다.
      if (row == null || !viewer.equals(normalizeEmail((String) row.get("invitee_email")))) {
        throw new ApiException(404, "초대를 찾을 수 없습니다.");
      }
      String current = (String) row.get("status");
      if (current.equals(target)) return false;
      if (!"pending".equals(current)) {
        throw ApiException.conflict(switch (current) {
          case "accepted" -> "이미 수락한 초대예요.";
          case "rejected" -> "이미 거절한 초대예요.";
          case "expired" -> "기한이 지난 초대예요. 다시 초대를 받아 주세요.";
          default -> "취소된 초대예요.";
        });
      }
      if (Boolean.TRUE.equals(row.get("overdue"))) return true;
      invitations.updateInvitationResponse(invitationId, target);
      if ("accepted".equals(target)) {
        Number level = (Number) row.get("max_access_level");
        Number group = (Number) row.get("group_id");
        // 권한의 viewer_email은 member FK이므로 인증된 회원 이메일 원문을 저장한다.
        invitations.insertActiveGrant((String) row.get("owner_email"), viewerEmail,
            group == null ? null : group.longValue(), level.intValue());
      }
      return false;
    }));
    if (expired) {
      // 만료 정리는 응답 트랜잭션과 분리해 오류 응답과 함께 저장되게 한다.
      invitations.updateExpiredInvitationsForInvitee(viewer);
      throw ApiException.conflict("기한이 지난 초대예요. 다시 초대를 받아 주세요.");
    }
    return buildInvitationResponse(invitations.selectInvitation(invitationId));
  }

  // DB 컬럼명을 화면용 필드명으로 바꾸고 접근 등급 표기(L1~L4)를 덧붙인다.
  private static Map<String, Object> buildInvitationResponse(Map<String, Object> row) {
    Map<String, Object> result = new LinkedHashMap<>();
    Number level = (Number) row.get("max_access_level");
    Number group = (Number) row.get("group_id");
    result.put("id", ((Number) row.get("id")).longValue());
    result.put("ownerEmail", row.get("owner_email"));
    result.put("ownerName", row.get("owner_name"));
    result.put("inviteeEmail", row.get("invitee_email"));
    result.put("groupId", group == null ? null : group.longValue());
    result.put("maxAccessLevel", level.intValue());
    result.put("accessLabel", "L" + level.intValue());
    result.put("status", row.get("status"));
    result.put("expiresAt", row.get("expires_at"));
    result.put("respondedAt", row.get("responded_at"));
    result.put("createdAt", row.get("created_at"));
    return result;
  }

  private static String normalizeEmail(String email) {
    return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
  }
}
