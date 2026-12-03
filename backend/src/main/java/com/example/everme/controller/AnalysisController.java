package com.example.everme.controller;

import java.util.Map;
import java.io.IOException;
import java.util.concurrent.CancellationException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.AnalysisService;
import com.example.everme.service.OwnerDialogueService;

// 본인 대화의 분석 갱신과 영역별 요소 점수 조회를 제공한다.
@RestController
@RequestMapping(value = "/api/analysis", produces = "application/json")
public class AnalysisController {
    private final ApiMemberContext members;
    private final AnalysisService analysisService;
    private final OwnerDialogueService ownerDialogueService;

    public AnalysisController(ApiMemberContext members, AnalysisService analysisService, OwnerDialogueService ownerDialogueService) {
        this.members = members;
        this.analysisService = analysisService;
        this.ownerDialogueService = ownerDialogueService;
    }

    // [V] 대화 분석을 즉시 실행하고, 대시보드 평가도 반영한다.
    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refresh(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = members.email(authorization);
        return ResponseEntity.ok(ownerDialogueService.refreshPending(email));
    }

    // 분석 진행률과 최종 결과를 보내고 연결이 끊기면 남은 작업을 중단한다.
    @PostMapping(value = "/refresh/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> refreshStream(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = members.email(authorization);
        SseEmitter emitter = new SseEmitter(0L);
        Thread worker = Thread.ofVirtual().unstarted(() -> {
            Thread heartbeat = Thread.ofVirtual().start(() -> {
                try {
                    while (!Thread.currentThread().isInterrupted()) {
                        Thread.sleep(15_000);
                        emitter.send(SseEmitter.event().comment("keep-alive"));
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (IOException | IllegalStateException disconnected) {
                    emitter.completeWithError(disconnected);
                }
            });
            try {
                emitter.send(SseEmitter.event().name("ready").data(Map.of("stage", "preparing")));
                Map<String, Object> result = ownerDialogueService.refreshPending(email, progress -> {
                    try {
                        emitter.send(SseEmitter.event().name("progress").data(progress));
                    } catch (IOException | IllegalStateException disconnected) {
                        throw new CancellationException("분석 진행 연결이 종료되었습니다.");
                    }
                });
                emitter.send(SseEmitter.event().name("done").data(result));
                emitter.complete();
            } catch (Exception failure) {
                try {
                    emitter.send(SseEmitter.event().name("error").data(Map.of("message", "분석 연결이 종료되었습니다. 다시 시도해 주세요.")));
                    emitter.complete();
                } catch (IOException | IllegalStateException disconnected) {
                    emitter.completeWithError(disconnected);
                }
            } finally {
                heartbeat.interrupt();
            }
        });
        emitter.onCompletion(worker::interrupt);
        emitter.onTimeout(worker::interrupt);
        emitter.onError(failure -> worker.interrupt());
        worker.start();
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    // [V] 각 성향 분석 마다 하위 20개의 요소를 가져온다.
    @GetMapping("/{domain}/elements")
    public ResponseEntity<Map<String, Object>> getDomainElements(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("domain") String domain) {
        String email = members.email(authorization);
        return ResponseEntity.ok(analysisService.getDomainElements(email, domain));
    }
}
