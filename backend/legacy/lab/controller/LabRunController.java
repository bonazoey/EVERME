package com.example.everme.lab.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.dto.TopicRequest;
import com.example.everme.lab.service.LabRunService;
import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabRunController {
  private final LabRunService labRunService;

  public LabRunController(LabRunService labRunService) {
    this.labRunService = labRunService;
  }

  // 소유자 화면 초기화·자동 실행 시작 및 재개 후 실행 상태를 폴링한다.
  @GetMapping({"/members/{user}/runs/current", "/members/{user}/labRunService/current"})
  public LabResponse runState(@PathVariable String user) {
    return new LabResponse(labRunService.state(user));
  }

  // 1000개 테스트 버튼으로 자동 실행을 시작한다.
  @PostMapping({"/members/{user}/runs", "/members/{user}/labRunService"})
  public LabResponse run(
      @PathVariable String user, @Valid @RequestBody TopicRequest request) {
    Sessions entity = new Sessions();
    entity.setTopic(request.getTopic());
    return new LabResponse(labRunService.start(user, entity));
  }

  // 중단 버튼으로 현재 작업 후 정지를 요청한다.
  @PostMapping({"/members/{user}/runs/current/stop", "/members/{user}/labRunService/current/stop"})
  public LabResponse stop(@PathVariable String user) {
    return new LabResponse(labRunService.stop(user));
  }

  // 재개 버튼으로 미완료 자동 실행을 이어간다.
  @PostMapping({"/members/{user}/runs/current/resume", "/members/{user}/labRunService/current/resume"})
  public LabResponse resume(@PathVariable String user) {
    return new LabResponse(labRunService.start(user, null, true));
  }
}
