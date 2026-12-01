package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.service.OwnerDialogueService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OwnerConversationApiTests {
  private MockMvc mvc;
  private OwnerDialogueService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setup() {
    ApiMemberContext members = mock(ApiMemberContext.class);
    service = mock(OwnerDialogueService.class);
    ObjectProvider<OwnerDialogueService> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(service);
    when(members.email("Bearer test")).thenReturn("owner@example.com");
    when(service.message(eq("owner@example.com"), any(Sessions.class), any(SessionMessages.class)))
        .thenReturn(Map.of("id", 42L, "topic", "", "turns", List.of(
            Map.of("id", 1L, "user_text", "hello", "assistant_text", "reply"))));
    mvc = MockMvcBuilders.standaloneSetup(new OwnerConversationController(members, provider)).build();
  }

  @Test
  void firstMessageCreatesSessionForAuthenticatedOwner() throws Exception {
    mvc.perform(post("/api/owner/conversations").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(42))
        .andExpect(jsonPath("$.turns[0].assistant_text").value("reply"));
    verify(service).message(eq("owner@example.com"), argThat((Sessions s) -> s.getSessionId() == null),
        argThat((SessionMessages m) -> "hello".equals(m.getUserText())));
  }

  @Test
  void subsequentMessageUsesRequestedSession() throws Exception {
    mvc.perform(post("/api/owner/conversations/42/messages").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.turns[0].user_text").value("hello"));
    verify(service).message(eq("owner@example.com"), argThat((Sessions s) -> Long.valueOf(42).equals(s.getSessionId())),
        any(SessionMessages.class));
  }

  @Test
  void blankMessageDoesNotCallAiService() throws Exception {
    mvc.perform(post("/api/owner/conversations").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"  \"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(service);
  }
}
