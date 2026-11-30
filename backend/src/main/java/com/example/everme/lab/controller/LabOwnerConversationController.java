package com.example.everme.lab.controller;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.OwnerMessageRequest;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.dto.TopicRequest;
import com.example.everme.lab.service.LabOwnerConversationService;
import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabOwnerConversationController {
  private final LabOwnerConversationService conversations;

  public LabOwnerConversationController(LabOwnerConversationService conversations) {
    this.conversations = conversations;
  }

  // 사용자 선택 및 생성·분석·저장 후 대화 목록을 조회한다.
  @GetMapping("/members/{user}/batches")
  public List<LabQueryResponse.Session> batches(@PathVariable String user) {
    return conversations.batches(user);
  }

  // 대화 선택 및 목록 갱신 후 선택한 대화의 상세 내용을 조회한다.
  @GetMapping("/members/{user}/batches/{batch}")
  public LabQueryResponse.Detail batch(@PathVariable String user, @PathVariable Long batch) {
    return LabQueryResponse.Detail.from(conversations.batch(user, batch));
  }

  // 10쌍 생성 버튼으로 새 테스트 대화를 생성한다.
  @PostMapping("/members/{user}/batches")
  public LabResponse generate(
      @PathVariable String user, @Valid @RequestBody TopicRequest request) {
    Sessions entity = new Sessions();
    entity.setTopic(request.getTopic());
    return new LabResponse(conversations.generate(user, entity));
  }

  // 추가 대화 10쌍 버튼으로 같은 주제의 대화를 이어 생성한다.
  @PostMapping("/members/{user}/batches/{batch}/turns")
  public LabResponse append(@PathVariable String user, @PathVariable Long batch) {
    return new LabResponse(conversations.append(user, batch));
  }

  // 소유자 채팅 입력창의 전송 버튼 또는 Enter 입력을 처리한다.
  @PostMapping("/members/{user}/messages")
  public LabResponse message(
      @PathVariable String user, @Valid @RequestBody OwnerMessageRequest request) {
    Sessions session = new Sessions();
    session.setSessionId(request.getBatchId());
    session.setTopic(request.getTopic());
    SessionMessages message = new SessionMessages();
    message.setSessionId(request.getBatchId());
    message.setUserText(request.getContent());
    return new LabResponse(conversations.message(user, session, message));
  }
}
