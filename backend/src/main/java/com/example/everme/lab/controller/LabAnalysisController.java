package com.example.everme.lab.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.service.LabAnalysisService;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabAnalysisController {
  private final LabAnalysisService analysis;

  public LabAnalysisController(LabAnalysisService analysis) {
    this.analysis = analysis;
  }

  // 분석 버튼으로 대화 분석을 실행한다.
  @PostMapping("/members/{user}/batches/{batch}/analysis")
  public LabResponse analyze(@PathVariable String user, @PathVariable Long batch) {
    return new LabResponse(analysis.analyze(user, batch, false));
  }

  // 저장 버튼으로 분석 결과를 프로필에 반영한다.
  @PostMapping("/members/{user}/batches/{batch}/save")
  public LabResponse save(@PathVariable String user, @PathVariable Long batch) {
    return new LabResponse(analysis.save(user, batch, false));
  }
}
