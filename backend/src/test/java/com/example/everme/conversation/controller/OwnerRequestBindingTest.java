package com.example.everme.conversation.controller;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.conversation.entity.SessionMessages;
import com.example.everme.conversation.entity.Sessions;
import com.example.everme.conversation.service.VoiceService;
import com.example.everme.conversation.service.OwnerConversationService;
import com.example.everme.conversation.service.SessionService;
import com.example.everme.conversation.support.ActiveConversationStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

class OwnerRequestBindingTest {
    private final ApiMemberContext members = mock(ApiMemberContext.class);
    private final OwnerConversationService conversations = mock(OwnerConversationService.class);
    private final SessionService sessions = mock(SessionService.class);
    private final VoiceService audio = mock(VoiceService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        when(members.email(any())).thenReturn("owner@example.test");
        mvc = MockMvcBuilders.standaloneSetup(new OwnerConversationController(members, conversations, sessions, audio)).build();
    }

    @Test
    void messageIdentifiersComeFromPathAndCannotBeOverriddenByQuery() throws Exception {
        mvc.perform(delete("/api/owner/12/messages/34").param("conversationId", "99").param("messageId", "88"))
            .andExpect(status().isOk());
        ArgumentCaptor<SessionMessages> message = ArgumentCaptor.forClass(SessionMessages.class);
        verify(conversations).deactivateMessage(eq("owner@example.test"), message.capture());
        assertEquals(12L, message.getValue().getSessionId());
        assertEquals(34L, message.getValue().getId());
    }

    @Test
    void audioPathAndSegmentParamReachService() throws Exception {
        when(conversations.getAssistantText("owner@example.test", 12L, 34L)).thenReturn("첫 문장이에요. 두 번째 문장이에요.");
        MvcResult started = mvc.perform(get("/api/owner/12/messages/34/audio").param("segment", "1"))
            .andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(started))
            .andExpect(status().isOk()).andExpect(header().string("X-Audio-Segments", "2"));
        verify(audio).streamAnswerSpeech(eq("owner@example.test"), eq(" 두 번째 문장이에요."), any());
    }

    @Test
    void invalidAudioSegmentNeverCallsService() throws Exception {
        mvc.perform(get("/api/owner/12/messages/34/audio").param("segment", "-1"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(conversations, audio);
    }

    @Test
    void titleBodyAndPathBecomeSessionEntity() throws Exception {
        mvc.perform(patch("/api/owner/12").contentType("application/json")
            .content("{\"title\":\"New title\"}").param("conversationId", "99"))
            .andExpect(status().isNoContent());
        ArgumentCaptor<Sessions> captured = ArgumentCaptor.forClass(Sessions.class);
        verify(sessions).renameOwnerSession(eq("owner@example.test"), captured.capture());
        assertEquals(12L, captured.getValue().getSessionId());
        assertEquals("New title", captured.getValue().getTopic());
    }

    @Test
    void streamCombinesQueryOptionsWithEntityForBothNewAndExistingConversation() throws Exception {
        when(conversations.startReplyStream(anyString(), any(UUID.class), any(SessionMessages.class), any(), anyBoolean(), any()))
            .thenReturn(new ActiveConversationStream("owner@example.test", new AtomicBoolean(), Thread.currentThread()));
        String requestId = UUID.randomUUID().toString();
        mvc.perform(post("/api/owner/stream").param("requestId", requestId).param("conversationId", "999")
            .contentType("application/json").content("{\"content\":\"Hello\"}"))
            .andExpect(status().isOk());
        mvc.perform(post("/api/owner/12/messages/stream").param("requestId", requestId).param("conversationId", "999")
            .contentType("application/json").content("{\"content\":\"Again\"}"))
            .andExpect(status().isOk());
        ArgumentCaptor<SessionMessages> captured = ArgumentCaptor.forClass(SessionMessages.class);
        verify(conversations, times(2)).startReplyStream(eq("owner@example.test"), eq(UUID.fromString(requestId)), captured.capture(), isNull(), eq(false), any());
        assertNull(captured.getAllValues().get(0).getSessionId());
        assertEquals("Hello", captured.getAllValues().get(0).getUserText());
        assertEquals(12L, captured.getAllValues().get(1).getSessionId());
        assertEquals("Again", captured.getAllValues().get(1).getUserText());
    }
}
