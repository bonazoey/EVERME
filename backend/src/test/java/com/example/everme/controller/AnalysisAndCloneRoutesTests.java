package com.example.everme.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.common.LogFormatter;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.exception.ApiErrorHandler;
import com.example.everme.service.AnalysisService;
import com.example.everme.service.AssessmentService;
import com.example.everme.service.ConversationAccessService;
import com.example.everme.service.OwnerDialogueService;
import com.fasterxml.jackson.databind.ObjectMapper;

class AnalysisAndCloneRoutesTests {
  private final ApiMemberContext members = mock(ApiMemberContext.class);
  private final AnalysisService analysis = mock(AnalysisService.class);
  private final AssessmentService assessments = mock(AssessmentService.class);
  private final OwnerDialogueService dialogue = mock(OwnerDialogueService.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.standaloneSetup(
        new AnalysisController(members, analysis, dialogue),
        new CloneController(members, mock(ConversationAccessService.class), assessments,
            new LogFormatter(new ObjectMapper())))
        .setControllerAdvice(new ApiErrorHandler()).build();
    when(members.email("Bearer owner")).thenReturn("owner@example.invalid");
    when(members.email(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."));
  }

  // 새 분석 경로가 인증 회원을 기준으로 기존 서비스에 연결되는지 확인한다.
  @Test
  void analysisRoutesUseAuthenticatedOwner() throws Exception {
    when(analysis.getDomainElements("owner@example.invalid", "emotion"))
        .thenReturn(Map.of("domain", "emotion", "elements", List.of()));
    when(dialogue.refreshPending("owner@example.invalid"))
        .thenReturn(Map.of("analyzedSessions", 1));
    mvc.perform(get("/api/analysis/emotion/elements").header("Authorization", "Bearer owner"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.domain").value("emotion"));
    mvc.perform(post("/api/analysis/refresh").header("Authorization", "Bearer owner"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.analyzedSessions").value(1));
  }

  // 클론 경로로 옮겨도 대시보드 구조와 질문 분류를 유지하고 내부 스냅샷은 노출하지 않는다.
  @Test
  void refreshStreamSendsInitialAndProgressEventsWithoutProxyBuffering() throws Exception {
    doAnswer(call -> {
      java.util.function.Consumer<Map<String, Object>> progress = call.getArgument(1);
      progress.accept(Map.of("completed", 0, "total", 4, "stage", "analysis"));
      progress.accept(Map.of("completed", 4, "total", 4, "stage", "complete"));
      return Map.of("analyzedSessions", 1, "failedSessions", 0, "assessmentFailed", false);
    }).when(dialogue).refreshPending(eq("owner@example.invalid"), any());
    var result = mvc.perform(post("/api/analysis/refresh/stream").header("Authorization", "Bearer owner"))
        .andExpect(header().string("Cache-Control", "no-cache, no-transform"))
        .andExpect(header().string("X-Accel-Buffering", "no")).andReturn();
    result.getAsyncResult(5000);
    mvc.perform(asyncDispatch(result)).andExpect(status().isOk())
        .andExpect(content().string(containsString("event:ready")))
        .andExpect(content().string(containsString("event:progress")))
        .andExpect(content().string(containsString("event:done")));
  }

  // 클론 경로로 옮겨도 대시보드 구조와 질문 분류를 유지하고 내부 스냅샷은 노출하지 않는다.
  @Test
  void cloneRoutePreservesDashboardResponse() throws Exception {
    CloneAssessments assessment = new CloneAssessments();
    assessment.setId(11L);
    assessment.setOverallReadinessScore(new BigDecimal("25.00"));
    assessment.setInputSnapshot(Map.of("internal", "private"));
    CloneAssessmentDomains domain = new CloneAssessmentDomains();
    domain.setDomain("emotion");
    domain.setMissingInformation(List.of(
        Map.of("type", "suggestedQuestion", "text", "question"),
        Map.of("type", "missingInformation", "text", "gap")));
    when(assessments.getLatestCloneAssessment("owner@example.invalid")).thenReturn(assessment);
    when(assessments.getCloneAssessmentDomains(11L)).thenReturn(List.of(domain));
    when(assessments.getUserMessageCount("owner@example.invalid")).thenReturn(20L);
    mvc.perform(get("/api/clone").header("Authorization", "Bearer owner"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assessment.id").value(11))
        .andExpect(jsonPath("$.assessment.overallScore").value(25))
        .andExpect(jsonPath("$.assessment.inputSnapshot").doesNotExist())
        .andExpect(jsonPath("$.domains[0].suggestedQuestions[0]").value("question"))
        .andExpect(jsonPath("$.domains[0].missingInformation[0]").value("gap"))
        .andExpect(jsonPath("$.statistics.userMessageCount").value(20));
  }

  // 새 회원은 평가 없이도 빈 영역 목록과 통계를 조회할 수 있다.
  @Test
  void cloneRouteSupportsMemberWithoutAssessment() throws Exception {
    mvc.perform(get("/api/clone").header("Authorization", "Bearer owner"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assessment").isEmpty())
        .andExpect(jsonPath("$.domains").isEmpty())
        .andExpect(jsonPath("$.statistics.completedAssessmentCount").value(0));
    verify(assessments, never()).getCloneAssessmentDomains(any());
  }

  // 인증이 없으면 새 경로 모두 업무 서비스를 호출하기 전에 401을 반환한다.
  @Test
  void routesRequireAuthentication() throws Exception {
    mvc.perform(get("/api/analysis/emotion/elements")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/analysis/refresh")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/clone")).andExpect(status().isUnauthorized());
    verifyNoInteractions(analysis, assessments, dialogue);
  }
}
