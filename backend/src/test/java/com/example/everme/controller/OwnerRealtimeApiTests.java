package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerRealtimeService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.OwnerDialogueService;
import com.example.everme.service.OwnerAudioService;
import com.example.everme.service.OwnerConversationStreamService;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OwnerRealtimeApiTests {
  @Test
  void authenticatesSignalingAndHangupWithoutExposingProviderCredentials() throws Exception {
    ApiMemberContext members = mock(ApiMemberContext.class);
    OwnerRealtimeService service = mock(OwnerRealtimeService.class);
    when(members.email("Bearer test")).thenReturn("owner@example.com");
    when(members.email(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    var mvc = MockMvcBuilders.standaloneSetup(new OwnerConversationController(members,
        mock(OwnerConversationService.class), mock(OwnerDialogueService.class), mock(OwnerAudioService.class), service,
        mock(OwnerConversationStreamService.class))).build();
    String sdp = "v=0\nm=audio";
    UUID id = UUID.randomUUID();
    when(service.connect("owner@example.com", sdp)).thenReturn(Map.of("id", id.toString(), "sdp", "v=0"));
    mvc.perform(post("/owner/realtime").contentType("application/sdp").content(sdp))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(service);
    mvc.perform(post("/owner/realtime").header("Authorization", "Bearer test")
        .contentType("application/sdp").content(sdp))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.id").value(id.toString()));
    var order = inOrder(members, service);
    order.verify(members).email("Bearer test");
    order.verify(service).connect("owner@example.com", sdp);
    mvc.perform(delete("/owner/realtime/" + id))
        .andExpect(status().isUnauthorized());
    verify(service, never()).disconnect(anyString(), any());
    mvc.perform(delete("/owner/realtime/" + id).header("Authorization", "Bearer test"))
        .andExpect(status().isNoContent());
    verify(service).disconnect("owner@example.com", id);
  }
}
