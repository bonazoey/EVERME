package com.example.everme.controller;

import java.util.Map;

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

    // [V] 각 성향 분석 마다 하위 20개의 요소를 가져온다.
    @GetMapping("/{domain}/elements")
    public ResponseEntity<Map<String, Object>> getDomainElements(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable("domain") String domain) {
        String email = members.email(authorization);
        return ResponseEntity.ok(analysisService.getDomainElements(email, domain));
    }
}
