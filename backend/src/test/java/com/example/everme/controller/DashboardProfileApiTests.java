package com.example.everme.controller;

import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.service.JwtService;
import com.example.everme.service.ProfileService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;

class DashboardProfileApiTests {
  @Test
  void exposesCriteriaAndQuestionsWithoutRawEvidence() throws Exception {
    JwtService jwt = mock(JwtService.class);
    ProfileService profiles = mock(ProfileService.class);
    when(jwt.getEmail("Bearer token")).thenReturn("owner");
    CloneAssessments assessment = new CloneAssessments();
    assessment.setId(1L);
    assessment.setPolicyVersion("dashboard-readiness-v2");
    assessment.setOverallReadinessScore(BigDecimal.TEN);
    assessment.setInputSnapshot(Map.of("raw", "PRIVATE_RAW_TEXT"));
    CloneAssessmentDomains domain = new CloneAssessmentDomains();
    domain.setDomain("emotion");
    domain.setScore(BigDecimal.TEN);
    domain.setCoveredElementCount(1);
    domain.setCriterionResults(Map.of("coverage", Map.of("score", 5, "weight", 25)));
    domain.setExplanation("Evidence is limited");
    domain.setEvidence(List.of(Map.of("text", "PRIVATE_RAW_TEXT")));
    domain.setMissingInformation(List.of(Map.of("type", "missingInformation", "text", "More examples"),
        Map.of("type", "suggestedQuestion", "text", "What happened?")));
    when(profiles.getCloneAssessment("owner")).thenReturn(Map.of("assessment", assessment,
        "elements", List.of(domain), "statistics", Map.of()));
    var mvc = MockMvcBuilders.standaloneSetup(new ProfileController(jwt, profiles,
        com.example.everme.support.Catalog.load(new com.fasterxml.jackson.databind.ObjectMapper()))).build();
    mvc.perform(get("/api/profile/getDashboard").header("Authorization", "Bearer token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assessment.policyVersion").value("dashboard-readiness-v2"))
        .andExpect(jsonPath("$.domains[0].criteria.coverage.score").value(5))
        .andExpect(jsonPath("$.domains[0].suggestedQuestions[0]").value("What happened?"))
        .andExpect(jsonPath("$.domains[0].missingInformation[0]").value("More examples"))
        .andExpect(content().string(not(containsString("PRIVATE_RAW_TEXT"))));
    assessment.setPolicyVersion("dashboard-readiness-v1");
    domain.setCriterionResults(null);
    domain.setMissingInformation(List.of("Legacy missing detail"));
    mvc.perform(get("/api/profile/getDashboard").header("Authorization", "Bearer token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.domains[0].missingInformation[0]").value("Legacy missing detail"))
        .andExpect(jsonPath("$.domains[0].suggestedQuestions").isEmpty());
  }
}
