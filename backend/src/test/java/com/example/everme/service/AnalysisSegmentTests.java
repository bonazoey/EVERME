package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.AnalysisSegment;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class AnalysisSegmentTests {
  private final MemberDao members = mock(MemberDao.class);
  private final SessionDao sessions = mock(SessionDao.class);
  private final MessageDao messages = mock(MessageDao.class);
  private final MemberDataService records = mock(MemberDataService.class);
  private final TransactionTemplate tx = mock(TransactionTemplate.class);
  private final Ai ai = mock(Ai.class);
  private final MemoryService memories = mock(MemoryService.class);

  private AnalysisService service() {
    return new AnalysisService(members, sessions, messages, records, new ObjectMapper(), tx,
        mock(Catalog.class), mock(AiSchemas.class), ai, mock(Validation.class), mock(ProfileDao.class), memories);
  }

  @Test
  void fixesPartialCheckpointAndTailIntoIndependentSegmentsWithoutCallingLlm() {
    when(records.requireOwnerSession("owner", 1L)).thenReturn(Map.of("analysis", "{\"ownerAnalyzedThrough\":5}"));
    when(records.requireOwnerSession("owner", 2L)).thenReturn(Map.of("analysis", "{}"));
    List<Map<String, Object>> turns = new ArrayList<>();
    for (int i = 0; i < 45; i++) turns.add(Map.of("id", i + 1, "user_text", "message " + i));
    when(messages.selectAllSessionMessages(1L)).thenReturn(turns);
    when(messages.selectAllSessionMessages(2L)).thenReturn(List.of(Map.of("id", 99, "user_text", "tail")));
    List<AnalysisSegment> segments = service().preparePendingSegments("owner", List.of(1L, 2L));
    List<Integer> sizes = new ArrayList<>();
    for (AnalysisSegment segment : segments) sizes.add(segment.getTurns().size());
    assertEquals(List.of(15, 20, 5, 1), sizes);
    assertEquals(5, segments.get(0).getStart());
    assertEquals(45, segments.get(2).getEnd());
    assertEquals(2L, segments.get(3).getSessionId());
    verifyNoInteractions(ai, tx);
  }

  @Test
  void alreadySavedSegmentDoesNotOverwriteOrIncrementProfile() {
    when(tx.execute(any())).thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0)).doInTransaction(null));
    when(records.lockMember("owner")).thenReturn(Map.of("profile_version", 7));
    when(records.requireOwnerSession("owner", 1L)).thenReturn(Map.of("analysis", "{\"ownerAnalyzedThrough\":20}"));
    assertFalse(service().applySegment("owner", new AnalysisSegment(1L, 0, 20, List.of(), Set.of(), List.of()), Map.of()));
    verifyNoInteractions(sessions, members, memories, ai);
  }
}
