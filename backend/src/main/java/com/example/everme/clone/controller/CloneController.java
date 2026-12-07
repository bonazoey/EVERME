package com.example.everme.clone.controller;


import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.common.Log;
import com.example.everme.clone.entity.CloneAssessmentDomains;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.clone.service.AssessmentService;

import lombok.extern.slf4j.Slf4j;
import com.example.everme.common.ApiResponse;
import com.example.everme.access.service.ConversationAccessService;

/** Clone 기능별 엔드포인트. 이용 가능 클론은 초대 수락으로 받은 활성 권한(access_grants)에서 조회한다. */
@Slf4j
@RestController
@RequestMapping(value = "/api", produces = "application/json")
public class CloneController {
    private final ApiMemberContext members;
    private final ConversationAccessService access;
    private final AssessmentService assessmentService;
    private final Log logFormatter;

    public CloneController(ApiMemberContext members, ConversationAccessService access,
            AssessmentService assessmentService, Log logFormatter) {
        this.members = members;
        this.access = access;
        this.assessmentService = assessmentService;
        this.logFormatter = logFormatter;
    }

    // [V] 수집된 대시보드 현황을 가져온다.
    @GetMapping(value = "/clone", produces = "application/json")
    public ResponseEntity<Map<String, Object>> getCloneDashboard(@RequestHeader(value = "Authorization", required = false) String authorization) {

        String email = members.requireAuthenticatedEmail(authorization);
        CloneAssessments assessment = assessmentService.getLatestCloneAssessment(email);
        Map<String, Object> assessmentData = null;
        List<Map<String, Object>> domains = new ArrayList<>();

        // assessment에서 필요한 것만 뽑아서 담는 부분 (AI가 나를 평가한 나의 모습 카드)
        if (assessment != null) {
            assessmentData = new LinkedHashMap<>();
            assessmentData.put("id", assessment.getId());
            assessmentData.put("overallScore", assessment.getOverallReadinessScore()); // 전체 집계 비율
            assessmentData.put("completedAt", assessment.getCompletedAt());
            assessmentData.put("policyVersion", assessment.getPolicyVersion());
            assessmentData.put("summaryProfile", assessment.getMetrics() == null ? null : assessment.getMetrics().get("summaryProfile"));

            // 영역별 평가에서 화면에 표시할 값을 담는다.
            for (CloneAssessmentDomains row : assessmentService.getCloneAssessmentDomains(assessment.getId())) {
                Map<String, Object> domain = new LinkedHashMap<>();
                domain.put("domain", row.getDomain()); // 성향 분류 항목
                domain.put("score", row.getScore()); // 충분성 비율
                domain.put("criteria", row.getCriterionResults()); // 평가 기준
                domain.put("coveredElementCount", row.getCoveredElementCount()); // 근거 요소 개수
                domain.put("explanation", row.getExplanation()); // 평가 근거

                List<String> missing = new ArrayList<>();
                List<String> questions = new ArrayList<>();

                // 화면에서 주석처리된 부분
                if (row.getMissingInformation() != null) {
                    for (Object item : row.getMissingInformation()) {
                        if (item instanceof Map<?, ?> entry && entry.get("text") instanceof String text) {
                            if ("suggestedQuestion".equals(entry.get("type"))) {
                                questions.add(text); // 추천 질문 담기 (민형 화면이랑 연결해도 되는 부분)
                            } else if ("missingInformation".equals(entry.get("type"))) {
                                missing.add(text); // 부족한 정보 담기 (일단 사용 안 함)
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

    /** FR-079: 이용 가능한 클론. 권한 수가 많지 않아 전체를 최근 부여순으로 반환한다. */
    @GetMapping("/viewer/clones")
    public ResponseEntity<?> getAvailableClones(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String viewer = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(new ApiResponse(access.getAvailableClones(viewer)));
    }
}
