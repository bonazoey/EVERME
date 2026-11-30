package com.example.everme.service;

import com.example.everme.dao.SessionDao;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

// 컨트롤러가 DB에 직접 접근하지 않도록 대화 참여자·클론 접근 범위를 확인한다.
@Service
public class ConversationAccessService {
  private final ObjectProvider<SessionDao> sessions;

  public ConversationAccessService(ObjectProvider<SessionDao> sessions) {
    this.sessions = sessions;
  }

  // 초대·공개 권한 기능 이관 전에는 본인 클론만 허용한다.
  public void requireCloneAccess(String ownerEmail, String viewerEmail) {
    if (!viewerEmail.equals(ownerEmail)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "타인 클론 접근 권한 연동이 필요합니다.");
    }
  }

  // 로그인 이용자가 참여하는 대변인 대화인지 확인하고 소유자 이메일을 반환한다.
  public String ownerForViewer(String viewerEmail, Long conversationId) {
    SessionDao dao = sessions.getIfAvailable();
    if (dao == null) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대화 서비스 이관이 필요합니다.");
    }
    Map<String, Object> session = dao.selectSessionParticipants(conversationId);
    if (session == null || !viewerEmail.equals(session.get("viewer_email"))
        || !"viewer".equals(session.get("conversation_type"))) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "대화를 찾을 수 없습니다.");
    }
    String ownerEmail = (String) session.get("owner_email");
    requireCloneAccess(ownerEmail, viewerEmail);
    return ownerEmail;
  }
}
