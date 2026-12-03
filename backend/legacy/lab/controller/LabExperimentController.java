package com.example.everme.lab.controller;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.ai.OpenAiLabClient;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.service.LabExperimentService;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabExperimentController {
  private final LabExperimentService experiments;
  private final OpenAiLabClient openAiLabClient;

  public LabExperimentController(LabExperimentService experiments, OpenAiLabClient openAiLabClient) {
    this.experiments = experiments;
    this.openAiLabClient = openAiLabClient;
  }

  // 화면 진입 시 분석 요소 카탈로그를 조회한다.
  @GetMapping("/catalog")
  public LabResponse catalog() {
    return new LabResponse(experiments.catalog());
  }

  // 화면 진입 시 모델명과 API 키 설정 여부를 조회한다.
  @GetMapping("/config")
  public LabResponse config() {
    return new LabResponse(experiments.config());
  }

  // JSON 내보내기 버튼으로 실험 결과를 조회한다.
  @GetMapping("/members/{user}/export")
  public LabQueryResponse.Export export(@PathVariable String user) {
    return experiments.export(user);
  }

  // 별도 점검 요청으로 모델 접근 권한을 확인한다. 현재 화면에 연결된 버튼은 없다.
  @PostMapping("/models/check")
  public List<String> checkModels() {
    return openAiLabClient.checkModels();
  }
}
