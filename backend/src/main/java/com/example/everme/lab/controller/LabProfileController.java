package com.example.everme.lab.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.service.LabProfileService;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabProfileController {
  private final LabProfileService profiles;

  public LabProfileController(LabProfileService profiles) {
    this.profiles = profiles;
  }

  // 소유자 화면의 사용자 선택·자동 실행 상태 갱신 시 프로필을 조회한다.
  @GetMapping("/members/{user}/profile")
  public LabResponse profile(@PathVariable String user) {
    return new LabResponse(profiles.snapshot(user));
  }
}
