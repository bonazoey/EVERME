package com.example.everme.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.service.JwtService;
import com.example.everme.service.ProfileService;

import lombok.extern.slf4j.Slf4j;

// 회원 기본정보와 구분해 로그인 회원의 누적 성향 점수를 조회한다.
@RestController
@RequestMapping("/api/profile")
@Slf4j
public class ProfileController {

  // 필드
  private final JwtService jwtService;
  private final ProfileService profileService;

  // 생성자
  public ProfileController(JwtService jwtService, ProfileService profileService) {
    this.jwtService = jwtService;
    this.profileService = profileService;
  }

  // 수집된 정보 현황을 가져온다
  @GetMapping(value = "/getDashboard", produces = "application/json")
  public ResponseEntity<Map<String, Object>> getAnalysisProfile(@RequestHeader(value = "Authorization") String token) {
    // 토큰 잘라내기
    String email = jwtService.getEmail(token.substring(7));
    Map<String, Object> result = profileService.getCloneAssessment(email);

    Map<String, Object> assessmentData = null;
    List<Map<String, Object>> domains = new ArrayList<>();
    CloneAssessments assessment = (CloneAssessments) result.get("assessment");
    if (assessment != null) {
      assessmentData = new LinkedHashMap<>();
      assessmentData.put("id", assessment.getId());
      assessmentData.put("overallScore", assessment.getOverallReadinessScore());
      assessmentData.put("completedAt", assessment.getCompletedAt());
      assessmentData.put("policyVersion", assessment.getPolicyVersion());
      assessmentData.put("summaryProfile", assessment.getMetrics() == null
          ? null : assessment.getMetrics().get("summaryProfile"));

      @SuppressWarnings("unchecked")
      List<CloneAssessmentDomains> elements = (List<CloneAssessmentDomains>) result.get("elements");
      for (CloneAssessmentDomains row : elements) {
        Map<String, Object> domain = new LinkedHashMap<>();
        domain.put("domain", row.getDomain());
        domain.put("score", row.getScore());
        domain.put("criteria", row.getCriterionResults());
        domain.put("coveredElementCount", row.getCoveredElementCount());
        domain.put("explanation", row.getExplanation());
        List<String> missing = new ArrayList<>();
        List<String> questions = new ArrayList<>();
        if (row.getMissingInformation() != null) {
          for (Object item : row.getMissingInformation()) {
            if (item instanceof String text) missing.add(text);
            else if (item instanceof Map<?, ?> entry && entry.get("text") instanceof String text) {
              if ("suggestedQuestion".equals(entry.get("type"))) questions.add(text);
              else if ("missingInformation".equals(entry.get("type"))) missing.add(text);
            }
          }
        }
        domain.put("missingInformation", missing);
        domain.put("suggestedQuestions", questions);
        domains.add(domain);
      }
    }
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("assessment", assessmentData);
    response.put("domains", domains);
    response.put("statistics", result.get("statistics"));

    log.info("response: {}", response);
    return ResponseEntity.ok(response);
  }

}
