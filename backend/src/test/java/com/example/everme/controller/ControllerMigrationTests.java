package com.example.everme.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.entity.Member;
import com.example.everme.dao.AccessGrantDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.entity.SessionMessages;
import com.example.everme.entity.Sessions;
import com.example.everme.service.AnalysisService;
import com.example.everme.service.CloneConversationService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.ProfileService;
import com.example.everme.service.ConversationAccessService;
import com.example.everme.service.JwtService;
import com.example.everme.service.MemberService;
import io.jsonwebtoken.JwtException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ControllerMigrationTests {
  private final JwtService jwt = mock(JwtService.class);
  private final MemberService members = mock(MemberService.class);
  private final OwnerConversationService owner = mock(OwnerConversationService.class);
  private final CloneConversationService viewer = mock(CloneConversationService.class);
  private final AnalysisService analysis = mock(AnalysisService.class);
  private final ProfileService profiles = mock(ProfileService.class);
  private final SessionDao sessions = mock(SessionDao.class);
  // 권한 행을 반환하지 않으므로 타인 클론 접근은 403으로 거부된다.
  private final AccessGrantDao grants = mock(AccessGrantDao.class);
  private ApiMemberContext context;
  private MockMvc mvc;

  private <T> ObjectProvider<T> provider(Class<T> type, T bean) {
    StaticListableBeanFactory factory = new StaticListableBeanFactory();
    if (bean != null) factory.addBean("service", bean);
    return factory.getBeanProvider(type);
  }

  @BeforeEach
  void setup() {
    context = new ApiMemberContext(jwt, members);
    Member member = new Member();
    member.setEmail("me@example.test");
    when(jwt.getEmail("valid")).thenReturn(member.getEmail());
    when(members.getMember(member.getEmail())).thenReturn(member);
    mvc = MockMvcBuilders.standaloneSetup(
        new OwnerConversationController(context, provider(OwnerConversationService.class, owner)),
        new ViewerConversationController(context, provider(CloneConversationService.class, viewer),
            new ConversationAccessService(provider(SessionDao.class, sessions),
                provider(AccessGrantDao.class, grants))),
        new AnalysisController(context, provider(AnalysisService.class, analysis)),
        new ProfileController(context, provider(ProfileService.class, profiles)))
        .setControllerAdvice(new ApiErrorHandler()).build();
  }

  @Test
  void jwtSubjectOverridesAnyCallerIdentityAndMapsMessageEntity() throws Exception {
    when(owner.message(eq("me@example.test"), any(Sessions.class), any(SessionMessages.class)))
        .thenAnswer(call -> {
          assertEquals(12L, ((Sessions) call.getArgument(1)).getSessionId());
          assertEquals("hello", ((SessionMessages) call.getArgument(2)).getUserText());
          return Map.of("id", 12L);
        });
    mvc.perform(post("/api/owner/conversations/12/messages").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"content\":\"hello\",\"ownerEmail\":\"other@example.test\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(12));
    verify(owner).message(eq("me@example.test"), any(Sessions.class), any(SessionMessages.class));
  }

  @Test
  void missingInvalidAndInactiveAuthenticationNeverCallsAnalysis() throws Exception {
    mvc.perform(post("/api/me/analysis/conversations/12")).andExpect(status().isUnauthorized());
    when(jwt.getEmail("bad")).thenThrow(new JwtException("expired"));
    mvc.perform(post("/api/me/analysis/conversations/12").header("Authorization", "Bearer bad"))
        .andExpect(status().isUnauthorized());
    when(members.getMember("me@example.test")).thenReturn(null);
    mvc.perform(post("/api/me/analysis/conversations/12").header("Authorization", "Bearer valid"))
        .andExpect(status().isUnauthorized());
    Member inactive = new Member();
    inactive.setActive(false);
    when(members.getMember("me@example.test")).thenReturn(inactive);
    mvc.perform(post("/api/me/analysis/conversations/12").header("Authorization", "Bearer valid"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(analysis);
  }

  @Test
  void analysisSaveAndProfileUseAuthenticatedMember() throws Exception {
    when(analysis.analyze("me@example.test", 12L, false)).thenReturn(Map.of("phase", "analyzed"));
    when(analysis.save("me@example.test", 12L, false)).thenReturn(Map.of("phase", "saved"));
    when(profiles.snapshot("me@example.test")).thenReturn(Map.of("version", 1));
    mvc.perform(post("/api/me/analysis/conversations/12").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.phase").value("analyzed"));
    mvc.perform(post("/api/me/analysis/conversations/12/save").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.phase").value("saved"));
    mvc.perform(get("/api/me/analysis/profile").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(handler().handlerType(ProfileController.class));
  }

  @Test
  void disabledLabServiceReturns503WithoutBreakingRegistration() throws Exception {
    MockMvc disabled = MockMvcBuilders.standaloneSetup(
        new ProfileController(context, provider(ProfileService.class, null)))
        .setControllerAdvice(new ApiErrorHandler()).build();
    disabled.perform(get("/api/me/analysis/profile").header("Authorization", "Bearer valid"))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void viewerCannotOpenAnotherOwnerOrReadAnotherParticipantSession() throws Exception {
    mvc.perform(post("/api/viewer/conversations").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"ownerEmail\":\"other@example.test\"}"))
        .andExpect(status().isForbidden());
    when(sessions.selectSessionParticipants(12L)).thenReturn(Map.of(
        "owner_email", "me@example.test", "viewer_email", "other@example.test", "conversation_type", "viewer"));
    mvc.perform(get("/api/viewer/conversations/12").header("Authorization", "Bearer valid"))
        .andExpect(status().isNotFound());
    verifyNoInteractions(viewer);
  }

  @Test
  void selfCloneHistoryAndMessagesKeepAuthenticatedViewer() throws Exception {
    when(sessions.selectSessionParticipants(12L)).thenReturn(Map.of(
        "owner_email", "me@example.test", "viewer_email", "me@example.test", "conversation_type", "viewer"));
    when(viewer.history("me@example.test", "me@example.test")).thenReturn(Map.of("sessionId", "12"));
    when(viewer.answer(eq("me@example.test"), eq("me@example.test"), any(SessionMessages.class), eq(4)))
        .thenReturn(Map.of("answer", "reply"));
    mvc.perform(get("/api/viewer/conversations/12").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.sessionId").value("12"));
    mvc.perform(post("/api/viewer/conversations/12/messages").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"content\":\"hello\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("reply"));
  }

  @Test
  void answerEvidenceUsesCurrentAccessLevelAndBlocksOtherParticipants() throws Exception {
    when(sessions.selectSessionParticipants(12L)).thenReturn(Map.of(
        "owner_email", "me@example.test", "viewer_email", "me@example.test", "conversation_type", "viewer"));
    when(viewer.evidence("me@example.test", "me@example.test", 12L, 30L, 4))
        .thenReturn(Map.of("messageId", "30", "sources", List.of()));
    mvc.perform(get("/api/viewer/conversations/12/messages/30/evidence").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.messageId").value("30"));
    when(sessions.selectSessionParticipants(13L)).thenReturn(Map.of(
        "owner_email", "me@example.test", "viewer_email", "other@example.test", "conversation_type", "viewer"));
    mvc.perform(get("/api/viewer/conversations/13/messages/30/evidence").header("Authorization", "Bearer valid"))
        .andExpect(status().isNotFound());
  }

  @Test
  void createsSelfCloneSessionWithJwtViewerInsteadOfRequestViewer() throws Exception {
    when(viewer.start(eq("me@example.test"), any(Sessions.class), isNull()))
        .thenAnswer(call -> {
          assertEquals("me@example.test", ((Sessions) call.getArgument(1)).getViewerEmail());
          return Map.of("sessionId", "12");
        });
    mvc.perform(post("/api/viewer/conversations").header("Authorization", "Bearer valid")
        .contentType("application/json")
        .content("{\"ownerEmail\":\"me@example.test\",\"viewerEmail\":\"other@example.test\"}"))
        .andExpect(status().isCreated()).andExpect(jsonPath("$.sessionId").value("12"));
  }

  @Test
  void malformedMessageAndLegacyIdAreRejected() throws Exception {
    mvc.perform(post("/api/owner/conversations/12/messages").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"content\":\"\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/owner/conversations/not-a-number").header("Authorization", "Bearer valid"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(owner);
  }
}
