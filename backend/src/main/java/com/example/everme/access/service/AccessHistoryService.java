package com.example.everme.access.service;

import com.example.everme.access.dao.CloneAccessHistoryDao;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// 정보이용자가 소유자 클론에 접근·이용한 이력을 남기고, 소유자에게 최신순으로 보여 준다. FR-078
// 이력은 감사·조회용이라 저장에 실패해도 이용자의 요청은 막지 않는다. 질문·답변 본문과 토큰은 기록하지 않는다.
@Service
public class AccessHistoryService {
  // 접근 유형(action)
  public static final String CONVERSATION_START = "conversation.start";
  public static final String MESSAGE_SEND = "message.send";
  public static final String EVIDENCE_READ = "evidence.read";
  public static final String VOICE_CONNECT = "voice.connect";
  public static final String MESSAGE_AUDIO = "message.audio";
  public static final String MESSAGE_READ = "message.read";
  public static final String SUMMARY_READ = "summary.read";
  public static final String VOICE_RECOGNIZE = "voice.recognize";

  // 결과 상세 코드(reason_code)
  // 활성 권한이 없어 거부(초대 전·철회 후)
  public static final String NO_ACTIVE_GRANT = "no_active_grant";
  // 지금 등급보다 높은 등급으로 받은 답변이라 근거·음성을 거부
  public static final String LEVEL_EXCEEDED = "level_exceeded";
  // 허용했지만 등급 밖 근거 일부를 가림
  public static final String LEVEL_LIMITED = "level_limited";

  private static final String ALLOWED = "allowed";
  private static final String DENIED = "denied";
  // 한 번에 조회할 수 있는 최대 건수
  private static final int MAX_PAGE_SIZE = 100;
  private static final Logger log = LoggerFactory.getLogger(AccessHistoryService.class);

  private final CloneAccessHistoryDao historyDao;

  public AccessHistoryService(CloneAccessHistoryDao historyDao) {
    this.historyDao = historyDao;
  }

  // 허용된 접근을 기록한다. reasonCode는 일부를 가린 경우(level_limited)에만 쓴다.
  public void recordAllowedAccess(String ownerEmail, String viewerEmail, Long sessionId, String action, Integer accessLevel, String reasonCode) {
    record(ownerEmail, viewerEmail, sessionId, action, ALLOWED, reasonCode, accessLevel);
  }

  // 거부된 접근을 기록한다. 권한이 없어 거부했으면 accessLevel은 null이다.
  public void recordDeniedAccess(String ownerEmail, String viewerEmail, Long sessionId, String action, String reasonCode, Integer accessLevel) {
    record(ownerEmail, viewerEmail, sessionId, action, DENIED, reasonCode, accessLevel);
  }

  // 근거 조회 결과에서 등급 밖이라 가린 출처가 있으면 level_limited로 기록한다.
  public void recordEvidenceRead(String ownerEmail, String viewerEmail, Long sessionId, int accessLevel, Map<String, Object> evidence) {
    boolean limited = false;
    if (evidence.get("sources") instanceof List<?> sources) {
      for (Object source : sources) {
        if (source instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("hidden"))) {
          limited = true;
          break;
        }
      }
    }
    recordAllowedAccess(ownerEmail, viewerEmail, sessionId, EVIDENCE_READ, accessLevel, limited ? LEVEL_LIMITED : null);
  }

  // 소유자 본인의 이용은 정보이용자 이력이 아니라 남기지 않는다. 저장 오류는 로그만 남기고 삼킨다(이메일은 로그에 쓰지 않는다).
  private void record(String ownerEmail, String viewerEmail, Long sessionId, String action, String result, String reasonCode, Integer accessLevel) {
    if (ownerEmail == null || viewerEmail == null || viewerEmail.equalsIgnoreCase(ownerEmail)) return;
    try {
      historyDao.insertCloneAccessHistory(ownerEmail, viewerEmail, sessionId, action, result, reasonCode, accessLevel);
    } catch (RuntimeException failure) {
      log.warn("클론 접근 이력을 저장하지 못했습니다. action={} result={} cause={}", action, result, failure.getClass().getSimpleName());
    }
  }

  // 소유자 클론의 접근 이력을 최신순으로 page·size만큼 조회한다. viewerEmail이 있으면 그 정보이용자의 기록만 조회한다.
  // hideRoutine이면 허용된 대화 시작·근거 조회(일상 기록)를 빼고, 질문·음성 이용과 거부 기록만 보여 준다.
  public Map<String, Object> getAccessHistory(String ownerEmail, String viewerEmail, boolean hideRoutine, int page, int size) {
    int safePage = Math.max(page, 0);
    int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    String viewer = viewerEmail == null || viewerEmail.isBlank() ? null : viewerEmail.strip();
    List<Object> items = new ArrayList<>();
    for (Map<String, Object> row : historyDao.selectAllCloneAccessHistoryForOwner(ownerEmail, viewer, hideRoutine, safeSize, safePage * safeSize)) {
      Map<String, Object> item = new LinkedHashMap<>();
      Number session = (Number) row.get("session_id");
      item.put("id", ((Number) row.get("id")).longValue());
      item.put("viewerEmail", row.get("viewer_email"));
      item.put("viewerName", row.get("viewer_name"));
      item.put("sessionId", session == null ? null : session.longValue());
      item.put("action", row.get("action"));
      putResult(item, row);
      // 허용된 질문 기록에만 있는 질문 원문(답변 전에 중지됐으면 null)
      item.put("question", row.get("question"));
      item.put("createdAt", row.get("created_at"));
      items.add(item);
    }
    return buildPageResponse(items, safePage, safeSize, historyDao.selectCloneAccessHistoryCount(ownerEmail, viewer, hideRoutine));
  }

  // 정보이용자별 마지막 질문·거부 시각과 이용 통계, 현재 권한을 최근 접근순으로 page·size명씩 조회한다.
  // lastAccessAt은 허용된 대화 시작·근거 조회를 뺀 시각이라 펼친 목록(hideRoutine)의 맨 위 기록과 같다. 그런 기록이 없으면 null이다.
  // currentLevel·grantStatus·groupName은 지금 권한 기준이라 기록의 accessLevel(접근 당시 등급)과 다를 수 있다. 권한이 없으면 null이다.
  public Map<String, Object> getAccessViewers(String ownerEmail, int page, int size) {
    int safePage = Math.max(page, 0);
    int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    List<Object> items = new ArrayList<>();
    for (Map<String, Object> row : historyDao.selectAllCloneAccessViewersForOwner(ownerEmail, safeSize, safePage * safeSize)) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("viewerEmail", row.get("viewer_email"));
      item.put("viewerName", row.get("viewer_name"));
      item.put("lastAccessAt", row.get("last_access_at"));
      item.put("accessCount", ((Number) row.get("access_count")).longValue());
      item.put("questionCount", ((Number) row.get("question_count")).longValue());
      Number currentLevel = (Number) row.get("current_level");
      item.put("currentLevel", currentLevel == null ? null : currentLevel.intValue());
      item.put("grantStatus", row.get("grant_status"));
      item.put("groupName", row.get("group_name"));
      items.add(item);
    }
    return buildPageResponse(items, safePage, safeSize, historyDao.selectCloneAccessViewerCount(ownerEmail));
  }

  // 결과(result)·상세 코드(reason_code)·적용 등급을 응답에 넣는다.
  private static void putResult(Map<String, Object> item, Map<String, Object> row) {
    Number level = (Number) row.get("access_level");
    item.put("result", row.get("result"));
    item.put("reasonCode", row.get("reason_code"));
    item.put("accessLevel", level == null ? null : level.intValue());
  }

  private static Map<String, Object> buildPageResponse(List<Object> items, int page, int size, long total) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("items", items);
    result.put("page", page);
    result.put("size", size);
    result.put("total", total);
    return result;
  }
}
