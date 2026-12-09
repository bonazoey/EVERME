package com.example.everme.clone.controller;

import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.member.support.ApiMemberContext;
import com.example.everme.clone.service.AnalysisService;
import com.example.everme.clone.service.AnalysisJobService;

// 본인 대화의 분석 갱신과 영역별 요소 점수 조회를 제공한다.
@RestController
@RequestMapping(value = "/api/analysis", produces = "application/json")
public class AnalysisController {
    private final ApiMemberContext members;
    private final AnalysisService analysisService;
    private final AnalysisJobService jobs;

    public AnalysisController(ApiMemberContext members, AnalysisService analysisService, AnalysisJobService jobs) {
        this.members = members;
        this.analysisService = analysisService;
        this.jobs = jobs;
    }

    // 새로고침 버튼을 누르면 분석·평가를 시작하고, 처리 중인 작업이 있으면 이어서 사용한다.
    @PostMapping("/jobs")
    public ResponseEntity<Map<String, Object>> createAnalysisJob(@RequestHeader(value = "Authorization", required = false) String auth) {
        return ResponseEntity.accepted().body(jobs.registerJob(members.email(auth)));
    }

    // 화면을 다시 열면 마지막 분석·평가가 어디까지 진행됐는지 가져온다.
    @GetMapping("/jobs/latest")
    public Map<String, Object> getLatestAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization) {
        return jobs.getLatestJob(members.email(authorization));
    }

    // 분석·평가가 진행될 때마다 화면에 진행률을 보내고, 끝나면 완료를 알린다.
    @GetMapping(value = "/jobs/{jobId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> subscribeAnalysisJobEvents(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("jobId") Long jobId) {
        String email = members.email(authorization);
        SseEmitter emitter = jobs.subscribe(email, jobId);
        return ResponseEntity.ok().header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no").body(emitter);
    }

    // 성향 영역을 누르면 막대그래프에 쓸 20개 점수와 마우스를 올렸을 때 보여 줄 판단 이유·근거 발언을 가져온다.
    @GetMapping("/domains/{domain}/elements")
    public ResponseEntity<Map<String, Object>> getDomainElementScores(@RequestHeader(value = "Authorization", required = false) String auth, @PathVariable("domain") String domain) {
        String email = members.email(auth);
        return ResponseEntity.ok(analysisService.getDomainElements(email, domain));
    }
}
