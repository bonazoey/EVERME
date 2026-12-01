package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.RunDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerContextAnalysisTests {
  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void analyzesTwentyPairsOnceAndThenTheNextTwenty() throws Exception {
    ObjectMapper json = new ObjectMapper();
    MemberDao members = mock(MemberDao.class);
    SessionDao sessions = mock(SessionDao.class);
    MessageDao messages = mock(MessageDao.class);
    RunDao runs = mock(RunDao.class);
    MemberDataService records = mock(MemberDataService.class);
    TransactionTemplate tx = mock(TransactionTemplate.class);
    ProfileService profiles = mock(ProfileService.class);
    Ai ai = mock(Ai.class);
    Map<String, Object> member = new HashMap<>(Map.of("email", "owner", "profile_version", 0L));
    Map<String, Object> row = new HashMap<>(Map.of("analysis", "{}"));
    List<Map<String, Object>> turns = new ArrayList<>();
    when(records.requireMember("owner")).thenReturn(member);
    when(records.lockMember("owner")).thenReturn(member);
    when(records.requireBatch("owner", 42L)).thenReturn(row);
    when(messages.selectAllSessionMessages(42L)).thenReturn(turns);
    when(messages.selectAllSavedSources("owner")).thenReturn(List.of());
    when(profiles.snapshot("owner")).thenAnswer(call -> Map.of("version", member.get("profile_version"), "elements", Map.of()));
    when(profiles.merge(anyMap(), anyList())).thenReturn(Map.of());
    when(ai.structured(eq("analysis"), anyString(), anyMap(), anyMap()))
        .thenReturn(new Ai.Result(Map.of("observations", List.of(), "memories", List.of()), "mock", 0, 0, 0));
    doAnswer(call -> { ((Consumer<TransactionStatus>) call.getArgument(0)).accept(mock(TransactionStatus.class)); return null; })
        .when(tx).executeWithoutResult(any());
    when(sessions.updateSessionAnalysis(eq(42L), anyString())).thenAnswer(call -> {
      row.put("analysis", call.getArgument(1)); return 1;
    });
    when(members.updateProfileVersion(eq("owner"), anyLong())).thenAnswer(call -> {
      member.put("profile_version", ((Long) member.get("profile_version")) + 1); return 1;
    });
    AnalysisService service = new AnalysisService(members, sessions, messages, runs, records, json, tx,
        Catalog.load(json), new AiSchemas(), ai, mock(Validation.class), profiles,
        mock(OwnerConversationService.class), mock(MemoryService.class));
    for (int i = 1; i <= 19; i++) turns.add(turn(i));
    service.analyzeCompletedContexts("owner", 42L);
    verifyNoInteractions(ai);
    turns.add(turn(20));
    service.analyzeCompletedContexts("owner", 42L);
    service.analyzeCompletedContexts("owner", 42L);
    for (int i = 21; i <= 39; i++) turns.add(turn(i));
    service.analyzeCompletedContexts("owner", 42L);
    verify(ai, times(1)).structured(eq("analysis"), anyString(), anyMap(), anyMap());
    turns.add(turn(40));
    service.analyzeCompletedContexts("owner", 42L);
    ArgumentCaptor<Map> inputs = ArgumentCaptor.forClass(Map.class);
    verify(ai, times(2)).structured(eq("analysis"), anyString(), inputs.capture(), anyMap());
    List<Map<String, Object>> second = (List) inputs.getAllValues().get(1).get("sources");
    assertEquals(20, second.size());
    assertEquals("21", second.getFirst().get("id"));
    assertEquals("40", second.getLast().get("id"));
    verify(profiles, times(2)).updateProfile(eq("owner"), anyMap());
    assertEquals(40, json.readValue(row.get("analysis").toString(), Map.class).get("ownerAnalyzedThrough"));
    for (int i = 41; i <= 47; i++) turns.add(turn(i));
    assertEquals(7, service.analyzePendingContexts("owner", 42L));
    assertEquals(0, service.analyzePendingContexts("owner", 42L));
    for (int i = 48; i <= 59; i++) turns.add(turn(i));
    service.analyzeCompletedContexts("owner", 42L);
    verify(ai, times(3)).structured(eq("analysis"), anyString(), anyMap(), anyMap());
    turns.add(turn(60));
    service.analyzeCompletedContexts("owner", 42L);
    ArgumentCaptor<Map> refreshedInputs = ArgumentCaptor.forClass(Map.class);
    verify(ai, times(4)).structured(eq("analysis"), anyString(), refreshedInputs.capture(), anyMap());
    List<Map<String, Object>> remaining = (List) refreshedInputs.getAllValues().get(3).get("sources");
    assertEquals(13, remaining.size());
    assertEquals("48", remaining.getFirst().get("id"));
    assertEquals("60", remaining.getLast().get("id"));
    assertEquals(60, json.readValue(row.get("analysis").toString(), Map.class).get("ownerAnalyzedThrough"));
  }

  private Map<String, Object> turn(int i) {
    return Map.of("id", (long) i, "user_text", "message " + i, "assistant_text", "reply");
  }
}
