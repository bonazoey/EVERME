package com.example.everme.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PathVariable;
import com.example.everme.dto.ProfileDomainResponse;
import com.example.everme.support.Catalog;
import com.example.everme.support.ProfileRowReader;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import io.jsonwebtoken.JwtException;

import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.service.JwtService;
import com.example.everme.service.ProfileService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.common.ApiMemberContext;

import lombok.extern.slf4j.Slf4j;

// 회원 기본정보와 구분해 로그인 회원의 누적 성향 점수를 조회한다.
@RestController
@RequestMapping("/profile")
@Slf4j
public class ProfileController {

  // 필드
  private final JwtService jwtService;
  private final ProfileService profileService;
  private final Catalog catalog;
  private final ApiMemberContext members;
  private final OwnerConversationService ownerConversationService;

  // 생성자
  public ProfileController(JwtService jwtService, ProfileService profileService, Catalog catalog,
      ApiMemberContext members, OwnerConversationService ownerConversationService) {
    this.jwtService = jwtService;
    this.profileService = profileService;
    this.catalog = catalog;
    this.members = members;
    this.ownerConversationService = ownerConversationService;
  }

  // 인증 회원의 미분석 대화를 반영하고 누적 프로필의 대시보드 평가를 갱신한다.
  @PostMapping(value = "/refresh", produces = "application/json")
  public ResponseEntity<Map<String, Object>> refresh(@RequestHeader(value = "Authorization", required = false) String auth) {
    String email = members.email(auth);
    return ResponseEntity.ok(ownerConversationService.refreshPending(email));
  }

  // 요소 명세는 일반 서비스 카탈로그에서 읽고 점수는 본인 프로필에서만 조회한다.
  @GetMapping(value = "/domains/{domain}", produces = "application/json")
  public ProfileDomainResponse domain(@RequestHeader(value = "Authorization", required = false) String token, @PathVariable("domain") String domain) {
    if (token == null || !token.startsWith("Bearer ")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다.");
    String email;
    try {
      email = jwtService.getEmail(token.substring(7));
    } catch (JwtException | IllegalArgumentException failure) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증 정보를 확인해 주세요.");
    }
    catalog.requireDomain(domain);
    Object stored = profileService.domainProfile(email, domain);
    ProfileRowReader row = stored == null ? null : new ProfileRowReader(stored);
    List<ProfileDomainResponse.Element> elements = new ArrayList<>();
    for (String code : catalog.domains().get(domain)) {
      Map<String, Object> element = catalog.element(code);
      elements.add(new ProfileDomainResponse.Element(code, (String) element.get("label"),
          row == null ? null : row.score(catalog.column(code))));
    }
    return new ProfileDomainResponse(domain, elements);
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
