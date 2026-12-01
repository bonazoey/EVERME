package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.ApiResponse;
import com.example.everme.service.OwnerDialogueService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

// 인증 회원의 미분석 대화와 대시보드 평가를 즉시 갱신한다.
@RestController
@Profile("!clone-lab")
public class DashboardAnalysisController {
  private final ApiMemberContext members;
  private final OwnerDialogueService dialogue;

  public DashboardAnalysisController(ApiMemberContext members, OwnerDialogueService dialogue) {
    this.members = members;
    this.dialogue = dialogue;
  }

  @PostMapping(value = "/api/me/analysis/refresh", produces = "application/json")
  public ApiResponse refresh(@RequestHeader(value = "Authorization", required = false) String authorization) {
    String email = members.email(authorization);
    return new ApiResponse(dialogue.refreshPending(email));
  }
}
