package com.example.everme.clone.controller;


import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.common.LogFormatter;
import com.example.everme.clone.entity.CloneAssessmentDomains;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.clone.service.AssessmentService;

import lombok.extern.slf4j.Slf4j;
import com.example.everme.common.ApiResponse;
import com.example.everme.access.service.ConversationAccessService;

// 내 클론의 평가 현황과 이용 가능한 클론 목록을 제공한다.
@Slf4j
@RestController
@RequestMapping(value = "/api", produces = "application/json")
public class CloneController {
    // 로그인 이용자 자신의 클론 이용 권한을 철회한다.
    @DeleteMapping("/viewer/clones")
    public ResponseEntity<Void> deleteAvailableClone(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam("ownerEmail") String ownerEmail) {
        access.deleteAvailableClone(members.email(auth), ownerEmail);
        return ResponseEntity.noContent().build();
    }

    private final ApiMemberContext members;
    private final ConversationAccessService access;
    private final AssessmentService assessmentService;
    private final LogFormatter logFormatter;

    public CloneController(ApiMemberContext members, ConversationAccessService access,
            AssessmentService assessmentService, LogFormatter logFormatter) {
        this.members = members;
        this.access = access;
        this.assessmentService = assessmentService;
        this.logFormatter = logFormatter;
    }

    // 최근 평가 결과와 누적 대화·평가 수를 조회한다.
    @GetMapping(value = "/clone", produces = "application/json")
    public ResponseEntity<Map<String, Object>> getCloneDashboard(@RequestHeader(value = "Authorization", required = false) String auth) {

        String email = members.email(auth);
        CloneAssessments assessment = assessmentService.getLatestCloneAssessment(email);
        Map<String, Object> assessmentData = null;
        List<Map<String, Object>> domains = new ArrayList<>();

        // 평가 전에는 assessment를 null, 영역별 결과를 빈 목록으로 반환한다.
        if (assessment != null) {
            assessmentData = new LinkedHashMap<>();
            assessmentData.put("id", assessment.getId());
            assessmentData.put("overallScore", assessment.getOverallReadinessScore());
            assessmentData.put("completedAt", assessment.getCompletedAt());
            assessmentData.put("policyVersion", assessment.getPolicyVersion());
            assessmentData.put("summaryProfile", assessment.getMetrics() == null ? null : assessment.getMetrics().get("summaryProfile"));

            for (CloneAssessmentDomains row : assessmentService.getCloneAssessmentDomains(assessment.getId())) {
                Map<String, Object> domain = new LinkedHashMap<>();
                domain.put("domain", row.getDomain());
                domain.put("score", row.getScore());
                domain.put("criteria", row.getCriterionResults());
                domain.put("coveredElementCount", row.getCoveredElementCount());
                domain.put("explanation", row.getExplanation());

                List<String> missing = new ArrayList<>();
                List<String> questions = new ArrayList<>();

                // 함께 저장된 부족 정보와 추천 질문을 응답에서는 별도 목록으로 나눈다.
                if (row.getMissingInformation() != null) {
                    for (Object item : row.getMissingInformation()) {
                        if (item instanceof Map<?, ?> entry && entry.get("text") instanceof String text) {
                            if ("suggestedQuestion".equals(entry.get("type"))) {
                                questions.add(text);
                            } else if ("missingInformation".equals(entry.get("type"))) {
                                missing.add(text);
                            }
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
        response.put("statistics", Map.of(
                "userMessageCount", assessmentService.getUserMessageCount(email),
                "completedAssessmentCount", assessmentService.getCompletedAssessmentCount(email)));

        if (log.isDebugEnabled())
            log.debug("대시보드 데이터: {}", logFormatter.pretty(response));
        return ResponseEntity.ok(response);
    }

    // 현재 이용 권한이 있는 클론을 권한 부여일 최신순으로 조회한다.
    @GetMapping("/viewer/clones")
    public ResponseEntity<?> getAvailableClones(@RequestHeader(value = "Authorization", required = false) String auth) {
        String viewer = members.email(auth);
        return ResponseEntity.ok(new ApiResponse(access.getAvailableClones(viewer)));
    }
}
