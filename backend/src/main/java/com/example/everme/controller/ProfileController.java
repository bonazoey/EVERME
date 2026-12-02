package com.example.everme.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.common.LogFormatter;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.service.JwtService;
import com.example.everme.service.OwnerConversationService;
import com.example.everme.service.ProfileService;

import lombok.extern.slf4j.Slf4j;

// 회원 기본정보와 구분해 로그인 회원의 누적 성향 점수를 조회한다.
@RestController
@RequestMapping("/profile")
@Slf4j
public class ProfileController {

    // [V] 필드
    private final JwtService jwtService;
    private final ProfileService profileService;
    private final ApiMemberContext members;
    private final OwnerConversationService ownerConversationService;
    private final LogFormatter logFormatter;

    // [V] 생성자
    public ProfileController(JwtService jwtService, ProfileService profileService, ApiMemberContext members, OwnerConversationService ownerConversationService, LogFormatter logFormatter) {
        this.jwtService = jwtService;
        this.profileService = profileService;
        this.members = members;
        this.ownerConversationService = ownerConversationService;
        this.logFormatter = logFormatter;
    }

    // [V] 대화 분석을 즉시 실행하고, 대시보드 평가도 반영한다.
    @PostMapping(value = "/refresh", produces = "application/json")
    public ResponseEntity<Map<String, Object>> refresh(@RequestHeader(value = "Authorization") String auth) {
        String email = members.email(auth);
        return ResponseEntity.ok(ownerConversationService.refreshPending(email));
    }

    // [V] 수집된 대시보드 현황을 가져온다.
    @GetMapping(value = "/getDashboard", produces = "application/json")
    public ResponseEntity<Map<String, Object>> getAnalysisProfile(@RequestHeader(value = "Authorization") String token) {

        String email = jwtService.getEmail(token);
        Map<String, Object> result = profileService.getCloneAssessment(email);
        Map<String, Object> assessmentData = null;
        List<Map<String, Object>> domains = new ArrayList<>();

        // assessment에서 필요한 것만 뽑아서 담는 부분 (AI가 나를 평가한 나의 모습 카드)
        CloneAssessments assessment = (CloneAssessments) result.get("assessment");
        if (assessment != null) {
            assessmentData = new LinkedHashMap<>();
            assessmentData.put("id", assessment.getId());
            assessmentData.put("overallScore", assessment.getOverallReadinessScore()); // 전체 집계 비율
            assessmentData.put("completedAt", assessment.getCompletedAt());
            assessmentData.put("policyVersion", assessment.getPolicyVersion());
            assessmentData.put("summaryProfile",
                    assessment.getMetrics() == null ? null : assessment.getMetrics().get("summaryProfile"));

            // elements에서 필요한 것만 뽑아서 담는 부분 (수집된 정보 현황 카드)
            @SuppressWarnings("unchecked") // 형 변환 확인했으니 경고 띄우지 말라는 어노테이션
            List<CloneAssessmentDomains> elements = (List<CloneAssessmentDomains>) result.get("elements");
            for (CloneAssessmentDomains row : elements) {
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
        response.put("statistics", result.get("statistics")); // 요약 카드 담기 (누적 대화 수, 누적 평가 수)

        if (log.isDebugEnabled())
            log.debug("대시보드 데이터:\n{}", logFormatter.pretty(response));
        return ResponseEntity.ok(response);
    }

    // [V] 각 성향 분석 마다 하위 20개의 요소를 가져온다.
    @GetMapping(value = "/traits/{domain}", produces = "application/json")
    public ResponseEntity<Map<String, Object>> domain(@RequestHeader(value = "Authorization") String auth,
            @PathVariable("domain") String domain) {
        String email = jwtService.getEmail(auth);
        return ResponseEntity.ok(profileService.domainTraits(email, domain));
    }

}
