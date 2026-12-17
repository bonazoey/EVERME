package com.example.everme.access.service;

import com.example.everme.access.dao.AccessGrantDao;
import com.example.everme.conversation.dao.SessionsDao;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 컨트롤러가 DB에 직접 접근하지 않도록 대화 참여자·클론 접근 범위를 확인한다.
@Service
public class ConversationAccessService {
  // 본인 클론은 모든 등급(L4)까지 이용할 수 있다.
  public static final int OWNER_LEVEL = 4;

  private final ObjectProvider<SessionsDao> sessions;
  private final ObjectProvider<AccessGrantDao> grants;

  public ConversationAccessService(ObjectProvider<SessionsDao> sessions, ObjectProvider<AccessGrantDao> grants) {
    this.sessions = sessions;
    this.grants = grants;
  }

  // 본인 클론이거나 초대 수락으로 받은 활성 권한이 있어야 한다. 허용된 최대 등급을 반환한다.
  // 대화 시작·이력 조회·질문마다 호출해 철회된 권한으로 기존 대화를 이어가지 못하게 한다.
  public int requireCloneAccess(String ownerEmail, String viewerEmail) {
    if (ownerEmail == null || viewerEmail == null) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "이 클론을 이용할 권한이 없습니다.");
    }
    if (viewerEmail.equalsIgnoreCase(ownerEmail)) return OWNER_LEVEL;
    Integer level = grantDao().selectActiveLevel(ownerEmail, viewerEmail);
    // 등급이 없거나 1 미만(DB 제약상 0도 저장 가능)이면 이용 권한이 없는 것으로 본다.
    if (level == null || level < 1) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "이 클론을 이용할 권한이 없습니다.");
    }
    return level;
  }

  // 로그인 이용자가 현재 이용할 수 있는 클론 목록을 반환한다.
  public Map<String, Object> getAvailableClones(String viewerEmail) {
    List<Object> items = grantDao().selectAllAvailableClones(viewerEmail).stream()
        .map(row -> {
          Map<String, Object> clone = new LinkedHashMap<>();
          int level = ((Number) row.get("max_access_level")).intValue();
          Number group = (Number) row.get("group_id");
          clone.put("ownerEmail", row.get("owner_email"));
          clone.put("ownerName", row.get("owner_name"));
          clone.put("maxAccessLevel", level);
          clone.put("accessLabel", "L" + level);
          clone.put("groupId", group == null ? null : group.longValue());
          clone.put("grantedAt", row.get("granted_at"));
          return (Object) clone;
        })
        .toList();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("items", items);
    return result;
  }

  // 로그인 이용자가 참여하는 대변인 대화인지 확인하고 소유자 이메일을 반환한다. 지금 클론 이용 권한도 확인한다.
  public String requireAccessibleConversationOwner(String viewerEmail, Long conversationId) {
    String ownerEmail = requireParticipantConversationOwner(viewerEmail, conversationId);
    requireCloneAccess(ownerEmail, viewerEmail);
    return ownerEmail;
  }

  // 로그인 이용자가 참여하는 대변인 대화인지만 확인하고 소유자 이메일을 반환한다(권한은 확인하지 않음).
  // 권한 거부도 접근 이력에 남겨야 하는 경로가 소유자를 먼저 알고 권한은 따로 확인할 때 쓴다.
  public String requireParticipantConversationOwner(String viewerEmail, Long conversationId) {
    SessionsDao dao = sessions.getIfAvailable();
    if (dao == null) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대화 서비스 이관이 필요합니다.");
    }
    Map<String, Object> session = dao.selectSessionParticipants(conversationId);
    if (session == null || !viewerEmail.equals(session.get("viewer_email"))
        || !"viewer".equals(session.get("conversation_type"))) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "대화를 찾을 수 없습니다.");
    }
    return (String) session.get("owner_email");
  }

  private AccessGrantDao grantDao() {
    AccessGrantDao dao = grants.getIfAvailable();
    if (dao == null) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "클론 이용 권한 서비스를 사용할 수 없습니다.");
    }
    return dao;
  }

    // 클론과 이력은 보존하고 로그인 이용자 자신의 이용 권한만 철회한다.
    public void deleteAvailableClone(String viewerEmail, String ownerEmail) {
        if (viewerEmail.equalsIgnoreCase(ownerEmail)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "자신의 클론은 여기서 삭제할 수 없습니다.");
        }
        grantDao().deleteViewerClone(ownerEmail, viewerEmail);
    }
}
