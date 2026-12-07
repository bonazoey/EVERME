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

    // 영속 작업을 등록하고 모델 실행을 기다리지 않고 응답한다.
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> registerAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.accepted().body(jobs.registerJob(members.requireAuthenticatedEmail(authorization), false));
    }

    // 재접속 시 활성 또는 최근 작업 상태를 복원한다.
    @GetMapping("/jobs/current")
    public Map<String, Object> getCurrentAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization) {
        return jobs.getLatestJob(members.requireAuthenticatedEmail(authorization));
    }

    // 본인 작업의 공개 진행 상태만 반환한다.
    @GetMapping("/jobs/{jobId}")
    public Map<String, Object> getAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("jobId") Long jobId) {
        return jobs.getJobStatus(members.requireAuthenticatedEmail(authorization), jobId);
    }

    // 기존 스트리밍 경로도 같은 영속 작업을 재사용한다.
    @Deprecated
    @PostMapping(value = "/refresh/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> registerAndSubscribeAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = members.requireAuthenticatedEmail(authorization);
        Map<String, Object> job = jobs.registerJob(email, false);
        return subscribe(email, Long.valueOf(job.get("jobId").toString()));
    }

    // 연결 종료는 구독만 종료한다. 작업 실행자는 중단하지 않는다.
    @GetMapping(value = "/jobs/{jobId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> subscribeAnalysisJob(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("jobId") Long jobId) {
        String email = members.requireAuthenticatedEmail(authorization);
        jobs.getJobStatus(email, jobId);
        return subscribe(email, jobId);
    }

    private ResponseEntity<SseEmitter> subscribe(String email, Long jobId) {
        SseEmitter emitter = new SseEmitter(0L);
        Thread subscriber = Thread.ofVirtual().unstarted(() -> {
            try {
                Map<String, Object> previous = null;
                int ticks = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    Map<String, Object> state = jobs.getJobStatus(email, jobId);
                    boolean terminal = !"running".equals(state.get("status"));
                    if (!state.equals(previous) || terminal) {
                        emitter.send(SseEmitter.event().name(terminal ? "done" : "progress").data(state));
                        previous = state;
                    } else if (++ticks % 15 == 0) {
                        emitter.send(SseEmitter.event().comment("keep-alive"));
                    }
                    if (terminal) { emitter.complete(); return; }
                    Thread.sleep(1000);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception disconnected) {
                emitter.completeWithError(disconnected);
            }
        });
        emitter.onCompletion(subscriber::interrupt);
        emitter.onTimeout(subscriber::interrupt);
        emitter.onError(failure -> subscriber.interrupt());
        subscriber.start();
        return ResponseEntity.ok().header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no").body(emitter);
    }
    // [V] 각 성향 분석 마다 하위 20개의 요소를 가져온다.
    @GetMapping("/{domain}/elements")
    public ResponseEntity<Map<String, Object>> getDomainElements(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("domain") String domain) {
        String email = members.requireAuthenticatedEmail(authorization);
        return ResponseEntity.ok(analysisService.getDomainElements(email, domain));
    }
}
