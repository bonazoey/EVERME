package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.everme.dao.EvidenceDao;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// 짧은 대답의 뜻을 정하는 직전 AI 질문·소유자 발언을 올바르게 꺼내는지 확인한다.
class NeighborContextServiceTests {
  private EvidenceDao dao;
  private NeighborContextService service;

  @BeforeEach
  void setup() {
    dao = mock(EvidenceDao.class);
    service = new NeighborContextService(dao);
  }

  private static Map<String, Object> turn(long anchorId, long id, String userText, String assistantText, Long memoryId) {
    Map<String, Object> row = new HashMap<>();
    row.put("anchor_id", anchorId);
    row.put("id", id);
    row.put("session_id", 184L);
    row.put("user_text", userText);
    row.put("assistant_text", assistantText);
    row.put("memory_id", memoryId);
    return row;
  }

  @Test
  void lastQuestionKeepsOnlyTheFinalQuestionSentence() {
    assertEquals("특히 좋아하는 애니 있어?", NeighborContextService.lastQuestion("오 로맨스 좋아하는구나! 특히 좋아하는 애니 있어?"));
    // AI의 의견 문장은 버리고 질문만 남긴다.
    assertEquals("어떤 부분이 제일 좋았어?",
        NeighborContextService.lastQuestion("오 프리렌! 잔잔한 분위기 속에서 감정이 천천히 쌓이는 게 좋더라. 어떤 부분이 제일 좋았어?"));
    // 질문 뒤에 말이 더 있어도 마지막 질문 문장을 고른다.
    assertEquals("어떤 장르 좋아해？", NeighborContextService.lastQuestion("어떤 장르 좋아해？ 나는 판타지가 좋더라."));
    assertEquals("뭐 먹었어?", NeighborContextService.lastQuestion("반가워.\n오늘 점심은\n뭐 먹었어?"));
  }

  @Test
  void lastQuestionIsNullWithoutQuestionAndTrimsLongSentence() {
    assertNull(NeighborContextService.lastQuestion("힘멜이 참 애틋하지. 반지 장면도 마음에 남아."));
    assertNull(NeighborContextService.lastQuestion(null));
    assertNull(NeighborContextService.lastQuestion("   "));
    String longQuestion = "가".repeat(200) + " 어떻게 생각해?";
    String trimmed = NeighborContextService.lastQuestion(longQuestion);
    assertTrue(trimmed.startsWith("…"));
    assertTrue(trimmed.endsWith("어떻게 생각해?"));
    assertTrue(trimmed.codePointCount(0, trimmed.length()) <= 121);
  }

  @Test
  void precedingTurnsLinksQuestionAndPreviousAnswer() {
    when(dao.selectAllPrecedingOwnerTurns("owner", List.of(929L, 930L), 3)).thenReturn(List.of(
        turn(929L, 928L, "로맨스", "오 로맨스 좋아하는구나! 특히 좋아하는 애니 있어?", null),
        turn(930L, 929L, "장송의 프리렌", "오 프리렌! 잔잔하더라. 어떤 부분이 제일 좋았어?", 232L)));
    Map<String, Map<String, Object>> turns = service.precedingTurns("owner", List.of("929", "memory:7", "930"), 3);

    assertEquals("특히 좋아하는 애니 있어?", turns.get("929").get("askedBefore"));
    Map<?, ?> recent = (Map<?, ?>) turns.get("929").get("previousAnswer");
    assertEquals("928", recent.get("id"));
    assertEquals("SESSION_RAG", recent.get("type"));
    // 장기기억으로 보관된 앞 행은 기억 id로 인용하게 한다.
    assertEquals("어떤 부분이 제일 좋았어?", turns.get("930").get("askedBefore"));
    Map<?, ?> archived = (Map<?, ?>) turns.get("930").get("previousAnswer");
    assertEquals("memory:232", archived.get("id"));
    assertEquals("MEMORY", archived.get("type"));
    assertEquals("장송의 프리렌", archived.get("content"));
  }

  @Test
  void precedingTurnsOmitsMissingPartsAndSkipsNonMessageIds() {
    when(dao.selectAllPrecedingOwnerTurns("owner", List.of(5L, 6L), 4)).thenReturn(List.of(
        turn(5L, 4L, "어제 등산 갔어", "좋았겠다. 날씨가 맑았지.", null),
        turn(6L, 5L, "  ", "어디로 갔어?", null)));
    Map<String, Map<String, Object>> turns = service.precedingTurns("owner", List.of("5", "6"), 4);
    // 질문 문장이 없으면 askedBefore 없이 앞 발언만 준다.
    assertFalse(turns.get("5").containsKey("askedBefore"));
    assertTrue(turns.get("5").containsKey("previousAnswer"));
    // 앞 발언이 비어 있으면 질문만 준다.
    assertEquals("어디로 갔어?", turns.get("6").get("askedBefore"));
    assertFalse(turns.get("6").containsKey("previousAnswer"));

    // 원문 id가 하나도 없으면 DB를 조회하지 않는다(위의 한 번만 호출됨).
    assertTrue(service.precedingTurns("owner", List.of("memory:3", "viewer:2"), 4).isEmpty());
    verify(dao, times(1)).selectAllPrecedingOwnerTurns(anyString(), any(), anyInt());
  }

  private static Map<String, Object> following(long anchorId, String anchorAssistant, long id, int rn, String userText, String assistantText, Integer level, Object deletedAt, Long memoryId) {
    Map<String, Object> row = new HashMap<>();
    row.put("anchor_id", anchorId);
    row.put("anchor_assistant_text", anchorAssistant);
    row.put("id", id);
    row.put("session_id", 184L);
    row.put("rn", rn);
    row.put("user_text", userText);
    row.put("assistant_text", assistantText);
    row.put("access_level", level);
    row.put("deleted_at", deletedAt);
    row.put("memory_id", memoryId);
    return row;
  }

  @Test
  void followingTurnsChainsAnswersWithTheirQuestions() {
    // "난 애니메이션이 좋아" 뒤: 어떤 장르? → 로맨스, 특히 좋아하는 애니? → 장송의 프리렌
    when(dao.selectAllFollowingOwnerTurns("owner", List.of(923L), 2)).thenReturn(List.of(
        following(923L, "오 애니메이션 좋아하는구나! 어떤 장르 좋아해?", 928L, 1, "로맨스", "오 로맨스 좋아하는구나! 특히 좋아하는 애니 있어?", 1, null, 233L),
        following(923L, "오 애니메이션 좋아하는구나! 어떤 장르 좋아해?", 929L, 2, "장송의 프리렌", "어떤 부분이 제일 좋았어?", 1, null, 232L)));
    List<Map<String, Object>> next = service.followingTurns("owner", List.of("923"), 1).get("923");
    assertEquals(2, next.size());
    assertEquals("memory:233", next.get(0).get("id"));
    assertEquals("어떤 장르 좋아해?", next.get(0).get("askedBefore"));
    assertEquals("memory:232", next.get(1).get("id"));
    assertEquals("특히 좋아하는 애니 있어?", next.get(1).get("askedBefore"));
    assertEquals("장송의 프리렌", next.get(1).get("content"));
  }

  @Test
  void followingTurnsStopsAtBlockedRowWithoutSkipping() {
    when(dao.selectAllFollowingOwnerTurns("owner", List.of(10L, 20L, 30L), 2)).thenReturn(List.of(
        // 첫 뒤 행이 등급 초과(L3 > L1)면 그 뒤 행이 L1이어도 붙이지 않는다.
        following(10L, "무슨 일 있었어?", 11L, 1, "병원 다녀왔어", "괜찮아?", 3, null, null),
        following(10L, "무슨 일 있었어?", 12L, 2, "응", "다행이다.", 1, null, null),
        // 두 번째 뒤 행이 삭제됐으면 첫 행까지만 붙인다.
        following(20L, "주말에 뭐 했어?", 21L, 1, "등산", "어디로?", 1, null, null),
        following(20L, "주말에 뭐 했어?", 22L, 2, "북한산", "좋다!", 1, "2026-12-04", null),
        // 미분류(등급 없음) 행은 L4가 아니면 막는다.
        following(30L, "뭐 먹었어?", 31L, 1, "김밥", "맛있었어?", null, null, null)));
    Map<String, List<Map<String, Object>>> result = service.followingTurns("owner", List.of("10", "20", "30"), 1);
    assertFalse(result.containsKey("10"));
    assertEquals(1, result.get("20").size());
    assertEquals("21", result.get("20").get(0).get("id"));
    assertEquals("SESSION_RAG", result.get("20").get(0).get("type"));
    assertFalse(result.containsKey("30"));
  }
}
