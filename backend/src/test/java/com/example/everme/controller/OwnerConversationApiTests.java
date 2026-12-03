package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.service.OwnerDialogueService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.OwnerAudioService;
import com.example.everme.service.OwnerRealtimeService;
import com.example.everme.service.OwnerConversationStreamService;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

class OwnerConversationApiTests {
  private MockMvc mvc;
  private OwnerConversationService service;
  private OwnerDialogueService dialogue;
  private OwnerAudioService audio;
  private ApiMemberContext members;

  @BeforeEach
  void setup() {
    members = mock(ApiMemberContext.class);
    service = mock(OwnerConversationService.class);
    dialogue = mock(OwnerDialogueService.class);
    audio = mock(OwnerAudioService.class);
    when(members.email("Bearer test")).thenReturn("owner@example.com");
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), isNull(), any()))
        .thenReturn(Map.of("id", 42L, "topic", "", "turns", List.of(
            Map.of("id", 1L, "user_text", "hello", "assistant_text", "reply"))));
    when(dialogue.message(eq("owner@example.com"), any(SessionMessages.class), isNull(), isNull(), any()))
        .thenReturn(Map.of("id", 42L, "topic", "", "turns", List.of(
            Map.of("id", 1L, "user_text", "hello", "assistant_text", "reply"))));
    mvc = MockMvcBuilders.standaloneSetup(new OwnerConversationController(members, service, dialogue, audio,
        mock(OwnerRealtimeService.class), new OwnerConversationStreamService(dialogue, audio))).build();
  }

  @Test
  void listsConversationsDirectlyWithoutRunningDialogueAnalysis() throws Exception {
    QueryResponse.Session first = new QueryResponse.Session();
    first.setId(41L);
    QueryResponse.Session second = new QueryResponse.Session();
    second.setId(42L);
    when(service.batches("owner@example.com")).thenReturn(List.of(first, second));
    mvc.perform(get("/owner").param("page", "1").param("size", "1")
        .header("Authorization", "Bearer test"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].id").value(42));
    verify(service).batches("owner@example.com");
    verifyNoInteractions(dialogue);
  }

  @Test
  void paginationDtoKeepsDefaultsForAbsentAndEmptyQueryValues() throws Exception {
    List<QueryResponse.Session> sessions = new java.util.ArrayList<>();
    for (int index = 0; index < 25; index++) {
      QueryResponse.Session session = new QueryResponse.Session();
      session.setId((long) index);
      sessions.add(session);
    }
    when(service.batches("owner@example.com")).thenReturn(sessions);
    mvc.perform(get("/owner").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(20));
    mvc.perform(get("/owner").param("page", "").param("size", "").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(20));
  }

  @Test
  void streamOptionsDtoRejectsMissingAndMalformedRequestIdentifiers() throws Exception {
    for (String requestId : new String[] {"", "invalid"}) {
      var request = post("/owner/stream").header("Authorization", "Bearer test")
          .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}");
      if (!requestId.isEmpty()) request.param("requestId", requestId);
      mvc.perform(request).andExpect(status().isBadRequest());
    }
    verifyNoInteractions(dialogue);
  }

  @Test
  void returnsAnalyzedQuestionsForAuthenticatedOwner() throws Exception {
    when(service.conversationStarters("owner@example.com")).thenReturn(List.of("첫 질문?", "둘째 질문?", "셋째 질문?"));
    mvc.perform(get("/owner/topics")
        .header("Authorization", "Bearer test"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0]").value("첫 질문?"))
        .andExpect(jsonPath("$[2]").value("셋째 질문?"));
    verify(service).conversationStarters("owner@example.com");
    verifyNoInteractions(dialogue);
  }

  @Test
  void sendsSelectedQuestionWithTheOwnersAnswer() throws Exception {
    when(dialogue.create(eq("owner@example.com"), anyString(),
        eq("어떤 경험이 있었나요?"), isNull(), any()))
        .thenReturn(Map.of("id", 42L, "topic", "", "turns", List.of(
            Map.of("id", 1L, "user_text", "지난여름", "assistant_text", "어땠나요?"))));
    mvc.perform(post("/owner").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\":\"지난여름\",\"selectedQuestion\":\"어떤 경험이 있었나요?\"}"))
        .andExpect(status().isCreated());
    verify(dialogue).create(eq("owner@example.com"), anyString(),
        eq("어떤 경험이 있었나요?"), isNull(), any());
  }

  @Test
  void firstMessageCreatesSessionForAuthenticatedOwner() throws Exception {
    mvc.perform(post("/owner").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(42))
        .andExpect(jsonPath("$.turns[0].assistant_text").value("reply"));
    verify(dialogue).create(eq("owner@example.com"), eq("hello"), isNull(), isNull(), any());
    verifyNoInteractions(service);
  }

  @Test
  void subsequentMessageUsesRequestedSession() throws Exception {
    mvc.perform(post("/owner/42/messages").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.turns[0].user_text").value("hello"));
    verify(dialogue).message(eq("owner@example.com"), argThat((SessionMessages m) -> Long.valueOf(42).equals(m.getSessionId())), isNull(), isNull(), any());
  }

  @Test
  void blankMessageDoesNotCallAiService() throws Exception {
    mvc.perform(post("/owner").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"  \"}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(dialogue);
  }

  @Test
  void correctsOnlyTheAuthenticatedOwnersMessage() throws Exception {
    when(service.correctMessage(eq("owner@example.com"), argThat(message -> message != null
        && Long.valueOf(42).equals(message.getSessionId()) && Long.valueOf(7).equals(message.getId())
        && "정정한 발언".equals(message.getUserText()))))
        .thenReturn(Map.of("id", 42L, "turns", List.of(Map.of("id", 7L,
            "user_text", "정정한 발언", "assistant_text", "새로운 답변"))));
    mvc.perform(patch("/owner/42/messages/7")
        .header("Authorization", "Bearer test").contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\":\"정정한 발언\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.turns[0].user_text").value("정정한 발언"))
        .andExpect(jsonPath("$.turns[0].assistant_text").value("새로운 답변"));
    verify(service).correctMessage(eq("owner@example.com"), argThat(message ->
        Long.valueOf(42).equals(message.getSessionId()) && Long.valueOf(7).equals(message.getId())
        && "정정한 발언".equals(message.getUserText())));
  }

  @Test
  void regeneratesOnlyTheAuthenticatedOwnersSavedMessage() throws Exception {
    when(service.regenerateMessage("owner@example.com", 42L, 7L))
        .thenReturn(Map.of("id", 42L, "turns", List.of(Map.of("id", 7L,
            "user_text", "기존 발언", "assistant_text", "새로운 답변"))));
    mvc.perform(post("/owner/42/messages/7/regenerate")
        .header("Authorization", "Bearer test"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.turns[0].user_text").value("기존 발언"))
        .andExpect(jsonPath("$.turns[0].assistant_text").value("새로운 답변"));
    verify(service).regenerateMessage("owner@example.com", 42L, 7L);
  }

  @Test
  void deactivatesOnlyTheAuthenticatedOwnersMessage() throws Exception {
    mvc.perform(delete("/owner/42/messages/7")
        .header("Authorization", "Bearer test"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conversationDeleted").value(false));
    verify(service).deactivateMessage("owner@example.com", 42L, 7L);
  }

  @Test
  void replaysOnlyTheOwnersSavedAnswerAsEvents() throws Exception {
    when(service.assistantText("owner@example.com", 42L, 7L)).thenReturn("저장된 답변");
    MvcResult pending = mvc.perform(get("/owner/42/messages/7/events")
        .header("Authorization", "Bearer test").accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(request().asyncStarted()).andReturn();
    pending.getAsyncResult(5000);
    MvcResult result = mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
        .andExpect(content().string(containsString("event:delta")))
        .andExpect(content().string(containsString("event:done"))).andReturn();
    org.junit.jupiter.api.Assertions.assertTrue(new String(result.getResponse().getContentAsByteArray(),
        java.nio.charset.StandardCharsets.UTF_8).contains("저장된 답변"));
  }

  @Test
  void transcribesBeforeFirstMessageAfterAuthenticationWithoutCreatingConversation() throws Exception {
    MockMultipartFile file = new MockMultipartFile("file", "recording.webm", "audio/webm", new byte[] {1, 2});
    when(audio.recognize(file)).thenReturn("첫 음성 입력");
    mvc.perform(multipart("/owner/speech")
        .file(file).header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.text").value("첫 음성 입력"));
    var order = inOrder(members, audio);
    order.verify(members).email("Bearer test");
    order.verify(audio).recognize(file);
    verifyNoInteractions(service, dialogue);
  }

  @Test
  void transcribesAudioOnlyAfterCheckingConversation() throws Exception {
    MockMultipartFile file = new MockMultipartFile("file", "recording.webm", "audio/webm", new byte[] {1, 2});
    when(audio.recognize(file)).thenReturn("인식한 말");
    mvc.perform(multipart("/owner/42/speech")
        .file(file).header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.text").value("인식한 말"));
    var order = inOrder(service, audio);
    order.verify(service).requireConversation("owner@example.com", 42L);
    order.verify(audio).recognize(file);
  }

  @Test
  void returnsAudioForTheOwnersSavedAnswer() throws Exception {
    when(service.assistantText("owner@example.com", 42L, 7L)).thenReturn("저장된 답변");
    when(audio.audio("owner@example.com", 42L, 7L, "저장된 답변")).thenReturn(new byte[] {1, 2, 3});
    mvc.perform(get("/owner/42/messages/7/audio")
        .header("Authorization", "Bearer test").accept("audio/wav"))
        .andExpect(status().isOk()).andExpect(content().contentType("audio/wav"))
        .andExpect(content().bytes(new byte[] {1, 2, 3}));
  }

  @Test
  void segmentAudioIsSelectedFromTheAuthorizedSavedAnswer() throws Exception {
    when(service.assistantText("owner@example.com", 42L, 7L)).thenReturn("첫 문장. 다음 문장.");
    when(audio.audioSegments("첫 문장. 다음 문장.")).thenReturn(List.of("첫 문장. ", "다음 문장."));
    when(audio.audio("owner@example.com", 42L, 7L, "첫 문장. ")).thenReturn(new byte[] {1, 2});
    mvc.perform(get("/owner/42/messages/7/audio").param("segment", "0")
        .param("conversationId", "999").param("messageId", "999")
        .header("Authorization", "Bearer test").accept("audio/wav"))
        .andExpect(status().isOk()).andExpect(header().string("X-Audio-Segments", "2"))
        .andExpect(content().bytes(new byte[] {1, 2}));
    var order = inOrder(service, audio);
    order.verify(service).assistantText("owner@example.com", 42L, 7L);
    order.verify(audio).audioSegments("첫 문장. 다음 문장.");
    order.verify(audio).audio("owner@example.com", 42L, 7L, "첫 문장. ");
  }

  @Test
  void voiceStreamPreparesAudioEarlyButSendsItOnlyAfterTheAnswerIsSaved() throws Exception {
    CountDownLatch audioStarted = new CountDownLatch(1), saveAllowed = new CountDownLatch(1);
    UUID requestId = UUID.randomUUID();
    when(audio.prepareAudio("owner@example.com", requestId, "첫 문장.")).thenAnswer(invocation -> {
      audioStarted.countDown();
      return new byte[] {1, 2, 3};
    });
    when(audio.audioSegments("첫 문장. 나머지 답변.")).thenReturn(List.of("첫 문장.", " 나머지 답변."));
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), any(), any())).thenAnswer(invocation -> {
      Consumer<String> delta = invocation.getArgument(3);
      delta.accept("첫 문장. ");
      if (!audioStarted.await(5, TimeUnit.SECONDS)) throw new AssertionError("음성 준비가 시작되지 않음");
      if (!saveAllowed.await(5, TimeUnit.SECONDS)) throw new AssertionError("저장 대기 시간 초과");
      delta.accept("나머지 답변.");
      return Map.of("id", 42L, "turns", List.of(Map.of("id", 7L, "assistant_text", "첫 문장. 나머지 답변.")));
    });
    MvcResult pending = mvc.perform(post("/owner/stream").param("voice", "true").param("requestId", requestId.toString())
        .header("Authorization", "Bearer test").contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\":\"안녕\"}")).andExpect(request().asyncStarted()).andReturn();
    try {
      org.junit.jupiter.api.Assertions.assertTrue(audioStarted.await(5, TimeUnit.SECONDS));
      org.junit.jupiter.api.Assertions.assertTrue(pending.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).contains("첫 문장."));
      org.junit.jupiter.api.Assertions.assertEquals("no", pending.getResponse().getHeader("X-Accel-Buffering"));
      org.junit.jupiter.api.Assertions.assertFalse(pending.getResponse().getContentAsString().contains("event:audio"));
    } finally { saveAllowed.countDown(); }
    pending.getAsyncResult(5000);
    mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
        .andExpect(content().string(containsString("event:audio")))
        .andExpect(content().string(containsString("AQID")))
        .andExpect(content().string(containsString("event:done")));
    verify(audio).prepareAudio("owner@example.com", requestId, "첫 문장.");
  }

  @Test
  void failedAudioPreparationStillReturnsTheSavedTextAnswer() throws Exception {
    when(audio.prepareAudio(anyString(), any(), anyString())).thenThrow(new IllegalStateException("생성 실패"));
    when(audio.audioSegments("저장된 답변")).thenReturn(List.of("저장된 답변"));
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), any(), any())).thenReturn(Map.of("id", 42L,
            "turns", List.of(Map.of("id", 7L, "assistant_text", "저장된 답변"))));
    MvcResult pending = mvc.perform(post("/owner/stream").param("voice", "true").param("requestId", UUID.randomUUID().toString())
        .header("Authorization", "Bearer test").contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\":\"안녕\"}")).andExpect(request().asyncStarted()).andReturn();
    pending.getAsyncResult(5000);
    mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
        .andExpect(content().string(containsString("event:audio_error")))
        .andExpect(content().string(containsString("event:done")));
  }

  @Test
  void textReplyDoesNotWaitForSpeakerAudioToFinishPreparing() throws Exception {
    CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1), completed = new CountDownLatch(1);
    UUID requestId = UUID.randomUUID();
    when(audio.prepareAudio("owner@example.com", requestId, "첫 문장.")).thenAnswer(invocation -> {
      started.countDown();
      if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("음성 준비 시간 초과");
      completed.countDown();
      return new byte[] {1, 2};
    });
    when(audio.audioSegments("첫 문장. 나머지 답변.")).thenReturn(List.of("첫 문장.", " 나머지 답변."));
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), any(), any())).thenAnswer(invocation -> {
      Consumer<String> delta = invocation.getArgument(3);
      delta.accept("첫 문장. ");
      if (!started.await(5, TimeUnit.SECONDS)) throw new AssertionError("음성 준비가 시작되지 않음");
      return Map.of("id", 42L, "turns", List.of(Map.of("id", 7L, "assistant_text", "첫 문장. 나머지 답변.")));
    });
    MvcResult pending = mvc.perform(post("/owner/stream").param("requestId", requestId.toString())
        .header("Authorization", "Bearer test").contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\":\"안녕\"}")).andExpect(request().asyncStarted()).andReturn();
    try {
      pending.getAsyncResult(5000);
      mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
          .andExpect(content().string(containsString("event:done")));
    } finally { release.countDown(); }
    org.junit.jupiter.api.Assertions.assertTrue(completed.await(5, TimeUnit.SECONDS));
  }

  @Test
  void stopsOnlyAnAuthorizedMessagesAudioTask() throws Exception {
    when(service.assistantText("owner@example.com", 42L, 7L)).thenReturn("저장된 답변");
    mvc.perform(post("/owner/42/messages/7/stop")
        .header("Authorization", "Bearer test")).andExpect(status().isNoContent());
    verify(audio).stop("owner@example.com", 42L, 7L);
  }

  @Test
  void renamesOnlyTheAuthenticatedOwnersConversation() throws Exception {
    mvc.perform(patch("/owner/42").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\" 새 제목 \"}"))
        .andExpect(status().isNoContent());
    verify(service).rename(eq("owner@example.com"), argThat(session ->
        Long.valueOf(42).equals(session.getSessionId()) && " 새 제목 ".equals(session.getTopic())));
  }

  @Test
  void rejectsBlankConversationTitle() throws Exception {
    mvc.perform(patch("/owner/42").header("Authorization", "Bearer test")
        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"   \"}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).rename(anyString(), any(Sessions.class));
  }

  @Test
  void deactivatesOnlyTheAuthenticatedOwnersConversation() throws Exception {
    mvc.perform(delete("/owner/42").header("Authorization", "Bearer test"))
        .andExpect(status().isNoContent());
    verify(service).deactivate("owner@example.com", 42L);
  }

  @Test
  @SuppressWarnings("unchecked")
  void streamsAnswerThenSendsSavedConversation() throws Exception {
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), any(), any()))
        .thenAnswer(call -> {
          ((Consumer<String>) call.getArgument(3)).accept("partial reply");
          return Map.of("id", 42L, "topic", "", "turns", List.of(
              Map.of("id", 1L, "user_text", "hello", "assistant_text", "partial reply")));
        });
    MvcResult pending = mvc.perform(post("/owner/stream")
        .param("requestId", UUID.randomUUID().toString())
        .header("Authorization", "Bearer test").accept(MediaType.TEXT_EVENT_STREAM)
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(request().asyncStarted()).andReturn();
    pending.getAsyncResult(5000);
    mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
        .andExpect(content().string(containsString("event:delta")))
        .andExpect(content().string(containsString("partial reply")))
        .andExpect(content().string(containsString("event:done")));
  }

  @Test
  void stopCancelsOnlyTheOwnersActiveStream() throws Exception {
    UUID requestId = UUID.randomUUID();
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch cancelled = new CountDownLatch(1);
    when(dialogue.create(eq("owner@example.com"), anyString(),
        isNull(), any(), any()))
        .thenAnswer(call -> {
          BooleanSupplier flag = call.getArgument(4);
          started.countDown();
          while (!flag.getAsBoolean()) {
            try { Thread.sleep(10); } catch (InterruptedException ignored) { }
          }
          cancelled.countDown();
          throw new java.util.concurrent.CancellationException();
        });
    MvcResult pending = mvc.perform(post("/owner/stream")
        .param("requestId", requestId.toString())
        .header("Authorization", "Bearer test").accept(MediaType.TEXT_EVENT_STREAM)
        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"hello\"}"))
        .andExpect(request().asyncStarted()).andReturn();
    org.junit.jupiter.api.Assertions.assertTrue(started.await(5, TimeUnit.SECONDS));
    mvc.perform(post("/owner/stream/" + requestId + "/stop")
        .header("Authorization", "Bearer other")).andExpect(status().isNotFound());
    mvc.perform(post("/owner/stream/" + requestId + "/stop")
        .header("Authorization", "Bearer test")).andExpect(status().isNoContent());
    org.junit.jupiter.api.Assertions.assertTrue(cancelled.await(5, TimeUnit.SECONDS));
    pending.getAsyncResult(5000);
    mvc.perform(asyncDispatch(pending)).andExpect(status().isOk())
        .andExpect(content().string(org.hamcrest.Matchers.not(containsString("event:done"))));
  }
}
