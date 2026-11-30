package com.example.everme.lab.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.dto.QuestionRequest;
import com.example.everme.lab.dto.SessionRequest;
import com.example.everme.lab.service.LabCloneConversationService;
import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabCloneConversationController {
  private final LabCloneConversationService labCloneConversationService;

  public LabCloneConversationController(LabCloneConversationService labCloneConversationService) {
    this.labCloneConversationService = labCloneConversationService;
  }

  // 정보이용자 화면의 사용자 선택 및 질문 전송 후 현재 대화 이력을 조회한다.
  @GetMapping("/members/{user}/sessions/current")
  public LabResponse history(
      @PathVariable String user, @RequestParam(required = false) String viewerEmail) {
    return new LabResponse(labCloneConversationService.history(user, viewerEmail == null ? user : viewerEmail));
  }

  // 새 대화 버튼·대화 선택 변경 시 시작한다. 이전 대화가 없으면 초기화에서도 호출한다.
  @PostMapping("/members/{user}/sessions")
  public LabResponse session(@PathVariable String user, @RequestBody SessionRequest request) {
    Sessions entity = new Sessions();
    entity.setViewerEmail(request.getViewerEmail());
    return new LabResponse(labCloneConversationService.start(user, entity, request.getBatchId()));
  }

  // 정보이용자 질문 폼의 전송 요청을 처리한다.
  @PostMapping("/members/{user}/questions")
  public LabResponse question(
    @PathVariable String user, @Valid @RequestBody QuestionRequest request) {
    SessionMessages entity = new SessionMessages();
    entity.setSessionId(request.getSessionId());
    entity.setUserText(request.getQuestion());
    return new LabResponse(labCloneConversationService.answer(user, request.getViewerEmail(), entity));
  }

}
