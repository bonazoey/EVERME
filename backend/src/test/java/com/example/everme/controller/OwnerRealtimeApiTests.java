package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.OwnerRealtimeService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OwnerRealtimeApiTests {
  @Test
  @SuppressWarnings("unchecked")
  void authenticatesSignalingAndHangupWithoutExposingProviderCredentials() throws Exception {
    ApiMemberContext members = mock(ApiMemberContext.class);
    OwnerRealtimeService service = mock(OwnerRealtimeService.class);
    ObjectProvider<OwnerRealtimeService> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(service);
    when(members.email("Bearer test")).thenReturn("owner@example.com");
    when(members.email(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    var mvc = MockMvcBuilders.standaloneSetup(new OwnerConversationController(members,
        mock(ObjectProvider.class), mock(ObjectProvider.class), mock(ObjectProvider.class), provider)).build();
    String sdp = "v=0\nm=audio";
    UUID id = UUID.randomUUID();
    when(service.connect("owner@example.com", sdp)).thenReturn(Map.of("id", id.toString(), "sdp", "v=0"));
    mvc.perform(post("/api/owner/conversations/realtime").contentType("application/sdp").content(sdp))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(service);
    mvc.perform(post("/api/owner/conversations/realtime").header("Authorization", "Bearer test")
        .contentType("application/sdp").content(sdp))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.id").value(id.toString()));
    var order = inOrder(members, service);
    order.verify(members).email("Bearer test");
    order.verify(service).connect("owner@example.com", sdp);
    mvc.perform(delete("/api/owner/conversations/realtime/" + id))
        .andExpect(status().isUnauthorized());
    verify(service, never()).disconnect(anyString(), any());
    mvc.perform(delete("/api/owner/conversations/realtime/" + id).header("Authorization", "Bearer test"))
        .andExpect(status().isNoContent());
    verify(service).disconnect("owner@example.com", id);
  }
}
