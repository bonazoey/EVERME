package com.example.everme.controller;

import com.example.everme.dto.*;
import java.util.UUID;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.service.AnalysisService;
import com.example.everme.dto.ApiResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

// 대화 분석·저장을 연결하고 기존 분석 정보 조회 골격은 유지한다.
@RestController
@RequestMapping(value = "/api/me/analysis", produces = "application/json")
public class AnalysisController {
    private final ApiMemberContext members;
    private final ObjectProvider<AnalysisService> analysisService;

    public AnalysisController(ApiMemberContext members, ObjectProvider<AnalysisService> analysisService) {
        this.members = members;
        this.analysisService = analysisService;
    }

    private AnalysisService service() {
        AnalysisService service = analysisService.getIfAvailable();
        if (service == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "분석 서비스를 사용할 수 없습니다.");
        return service;
    }


    /** FR-030~043: 분석 정보 목록. */
    @GetMapping("")
    public ResponseEntity<?> analysis(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return null;
    }

    /** FR-039,042,043: 분석 정보 상세·출처·변경 이력. */
    @GetMapping("/{informationId}")
    public ResponseEntity<?> analysisDetail(@PathVariable("informationId") UUID informationId) {
        return null;
    }

    // 로그인 회원의 대화를 분석한다. 프로필 저장은 별도 요청으로 수행한다.
    @PostMapping("/conversations/{conversationId}")
    public ApiResponse analyze(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable Long conversationId) {
        String email = members.email(authorization);
        return new ApiResponse(service().analyze(email, conversationId, false));
    }

    // 분석 결과를 로그인 회원의 누적 프로필에 반영한다.
    @PostMapping("/conversations/{conversationId}/save")
    public ApiResponse save(@RequestHeader(value = "Authorization", required = false) String authorization, @PathVariable Long conversationId) {
        String email = members.email(authorization);
        return new ApiResponse(service().save(email, conversationId, false));
    }
}
