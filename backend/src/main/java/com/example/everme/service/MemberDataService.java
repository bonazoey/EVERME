package com.example.everme.service;

import com.example.everme.common.SqlIdentifiers;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.exception.ApiException;
import java.util.Map;
import org.springframework.stereotype.Service;

// 대화 처리용 회원 조회·존재 확인·잠금을 담당한다. 인증은 기존 MemberService가 담당한다.
@Service
public class MemberDataService {
  private final MemberDao memberDao;
  private final SessionDao sessionDao;

  public MemberDataService(MemberDao memberDao, SessionDao sessionDao) {
    this.memberDao = memberDao;
    this.sessionDao = sessionDao;
  }

  // 사용자 존재를 확인하고 없으면 조회 오류를 발생시킨다.
  public Map<String, Object> requireMember(String email) {
    Map<String, Object> row = memberDao.selectMember(email);
    if (row == null) {
      throw new ApiException(404, "회원을 찾을 수 없습니다.");
    }
    return row;
  }

  // 계정 설정에서 선택한 AI 응답 스타일을 조회한다.
  public String personalityPrompt(String email) {
    Map<String, Object> settings = memberDao.selectSettings(email);
    return settings == null ? null : (String) settings.get("personalityPrompt");
  }

  // 음성 응답에 사용할 회원의 음성 코드를 조회한다.
  public String voiceCode(String email) {
    Map<String, Object> settings = memberDao.selectSettings(email);
    return settings == null ? "marin" : (String) settings.getOrDefault("voice", "marin");
  }

  // 후속 저장이 사용할 사용자 행 잠금을 획득한다.
  public Map<String, Object> lockMember(String email) {
    return memberDao.selectMemberForUpdate(email);
  }

  // 선택한 소유자의 사용자 대화 세션인지 확인한다.
  public Map<String, Object> requireOwnerSession(String email, Long sessionId) {
    Map<String, Object> row = sessionDao.selectOwnerSession(email, sessionId);
    if (row == null) {
      throw new ApiException(404, "대화 세션을 찾을 수 없습니다.");
    }
    return row;
  }

  // 허용된 테이블·컬럼인지 확인하고 다음 시퀀스 값을 조회한다.
  public Long nextId(String table, String column) {
    SqlIdentifiers.sequence(table, column);
    return memberDao.selectNextSerialValue(table, column);
  }

}
