package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerDialogueService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DashboardAnalysisApiTests {
  @Test
  void refreshUsesAuthenticatedMember() throws Exception {
    ApiMemberContext members = mock(ApiMemberContext.class);
    OwnerDialogueService dialogue = mock(OwnerDialogueService.class);
    when(members.email("Bearer test")).thenReturn("owner@example.com");
    when(dialogue.refreshPending("owner@example.com")).thenReturn(Map.of("analyzedSessions", 2,
        "failedSessions", 0, "assessmentFailed", false));
    MockMvc mvc = MockMvcBuilders.standaloneSetup(new DashboardAnalysisController(members, dialogue)).build();
    mvc.perform(post("/api/me/analysis/refresh").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.analyzedSessions").value(2));
    verify(dialogue).refreshPending("owner@example.com");
  }

  @Test
  void unauthenticatedRefreshDoesNotStartAnalysis() throws Exception {
    ApiMemberContext members = mock(ApiMemberContext.class);
    OwnerDialogueService dialogue = mock(OwnerDialogueService.class);
    when(members.email(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    MockMvc mvc = MockMvcBuilders.standaloneSetup(new DashboardAnalysisController(members, dialogue)).build();
    mvc.perform(post("/api/me/analysis/refresh")).andExpect(status().isUnauthorized());
    verifyNoInteractions(dialogue);
  }
}
