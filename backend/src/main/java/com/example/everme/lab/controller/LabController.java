package com.example.everme.lab.controller;

import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.everme.lab.ai.OpenAiLabClient;
import com.example.everme.lab.dto.OwnerMessageRequest;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.lab.dto.LabResponse;
import com.example.everme.lab.entity.Users;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.service.LabService.UserCreation;
import com.example.everme.lab.dto.QuestionRequest;
import com.example.everme.lab.dto.SessionRequest;
import com.example.everme.lab.dto.TopicRequest;
import com.example.everme.lab.dto.UserRequest;
import com.example.everme.lab.dto.UserCreatedResponse;
import com.example.everme.lab.service.LabCloneService;
import com.example.everme.lab.service.LabRunService;
import com.example.everme.lab.service.LabService;

import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabController {

  // 필드
  private final LabService labService;
  private final LabRunService labRunService;
  private final LabCloneService labCloneService;
  private final OpenAiLabClient openAiLabClient;

  // 생성자
  public LabController(
      LabService labService,
      LabRunService labRunService,
      LabCloneService labCloneService,
      OpenAiLabClient openAiLabClient) {
    this.labService = labService;
    this.labRunService = labRunService;
    this.labCloneService = labCloneService;
    this.openAiLabClient = openAiLabClient;
  }

  // ------------------------------------------------------------------------------------------------------------------
  // 화면 초기화(IIFE) 및 조회: 사용자 선택·화면 갱신·폴링에서도 재사용
  // ------------------------------------------------------------------------------------------------------------------

  // 화면 진입 시 분석 요소 카탈로그를 조회한다.
  @GetMapping("/catalog")
  public LabResponse catalog() {
    return new LabResponse(labService.catalog());
  }

  // 화면 진입 시 모델명과 API 키 설정 여부를 조회한다.
  @GetMapping("/config")
  public LabResponse config() {
    return new LabResponse(labService.config());
  }

  // 화면 진입 및 사용자 생성 후 테스트 사용자 목록을 조회한다.
  @GetMapping("/users")
  public List<LabQueryResponse.User> users() {
    return labService.users();
  }

  // 소유자 화면의 사용자 선택·자동 실행 상태 갱신 시 프로필을 조회한다.
  @GetMapping("/users/{user}/profile")
  public LabResponse profile(@PathVariable Long user) {
    return new LabResponse(labService.profile(user));
  }

  // 사용자 선택 및 생성·분석·저장 후 대화 목록을 조회한다.
  @GetMapping("/users/{user}/batches")
  public List<LabQueryResponse.Session> batches(@PathVariable Long user) {
    return labService.batches(user);
  }

  // 대화 선택 및 목록 갱신 후 선택한 대화의 상세 내용을 조회한다.
  @GetMapping("/users/{user}/batches/{batch}")
  public LabQueryResponse.Detail batch(@PathVariable Long user, @PathVariable Long batch) {
    return LabQueryResponse.Detail.from(labService.batch(user, batch));
  }

  // 소유자 화면 초기화·자동 실행 시작 및 재개 후 실행 상태를 폴링한다.
  @GetMapping({"/users/{user}/runs/current", "/users/{user}/labRunService/current"})
  public LabResponse runState(@PathVariable Long user) {
    return new LabResponse(labRunService.state(user));
  }

  // 정보이용자 화면의 사용자 선택 및 질문 전송 후 현재 대화 이력을 조회한다.
  @GetMapping("/users/{user}/sessions/current")
  public LabResponse history(
      @PathVariable Long user, @RequestParam(required = false) Long actorUserId) {
    return new LabResponse(labCloneService.history(user, actorUserId == null ? user : actorUserId));
  }

  // ------------------------------------------------------------------------------------------------------------------
  // 화면 상호작용: 버튼 클릭·입력 전송으로 처리하는 요청
  // ------------------------------------------------------------------------------------------------------------------

  // 사용자 생성 폼에서 이름·인물 설정을 전송한다.
  @PostMapping("/users")
  public UserCreatedResponse create(@Valid @RequestBody UserRequest request) {
    Users entity = new Users();
    entity.setName(request.name());
    UserCreation result = labService.createUser(entity, request.seed());
    Users created = result.user();
    return new UserCreatedResponse(created.getId().toString(), created.getName(), result.metrics());
  }

  // 10쌍 생성 버튼으로 새 테스트 대화를 생성한다.
  @PostMapping("/users/{user}/batches")
  public LabResponse generate(
      @PathVariable Long user, @Valid @RequestBody TopicRequest request) {
    Sessions entity = new Sessions();
    entity.setTopic(request.topic());
    return new LabResponse(labService.generate(user, entity));
  }

  // 추가 대화 10쌍 버튼으로 같은 주제의 대화를 이어 생성한다.
  @PostMapping("/users/{user}/batches/{batch}/turns")
  public LabResponse append(@PathVariable Long user, @PathVariable Long batch) {
    return new LabResponse(labService.append(user, batch));
  }

  // 소유자 채팅 입력창의 전송 버튼 또는 Enter 입력을 처리한다.
  @PostMapping("/users/{user}/messages")
  public LabResponse message(
      @PathVariable Long user, @Valid @RequestBody OwnerMessageRequest request) {
        Sessions session = new Sessions();
    session.setSessionId(request.batchId());
    session.setTopic(request.topic());
    SessionMessages message = new SessionMessages();
    message.setSessionId(request.batchId());
    message.setUserText(request.content());
    return new LabResponse(labService.message(user, session, message));
  }

  // 분석 버튼으로 대화 분석을 실행한다.
  @PostMapping("/users/{user}/batches/{batch}/analysis")
  public LabResponse analyze(@PathVariable Long user, @PathVariable Long batch) {
    return new LabResponse(labService.analyze(user, batch, false));
  }

  // 저장 버튼으로 분석 결과를 프로필에 반영한다.
  @PostMapping("/users/{user}/batches/{batch}/save")
  public LabResponse save(@PathVariable Long user, @PathVariable Long batch) {
    return new LabResponse(labService.save(user, batch, false));
  }

  // JSON 내보내기 버튼으로 실험 결과를 조회한다.
  @GetMapping("/users/{user}/export")
  public LabQueryResponse.Export export(@PathVariable Long user) {
    return labService.export(user);
  }

  // 1000개 테스트 버튼으로 자동 실행을 시작한다.
  @PostMapping({"/users/{user}/runs", "/users/{user}/labRunService"})
  public LabResponse run(
      @PathVariable Long user, @Valid @RequestBody TopicRequest request) {
        Sessions entity = new Sessions();
    entity.setTopic(request.topic());
    return new LabResponse(labRunService.start(user, entity));
  }

  // 중단 버튼으로 현재 작업 후 정지를 요청한다.
  @PostMapping({"/users/{user}/runs/current/stop", "/users/{user}/labRunService/current/stop"})
  public LabResponse stop(@PathVariable Long user) {
    return new LabResponse(labRunService.stop(user));
  }

  // 재개 버튼으로 미완료 자동 실행을 이어간다.
  @PostMapping({"/users/{user}/runs/current/resume", "/users/{user}/labRunService/current/resume"})
  public LabResponse resume(@PathVariable Long user) {
    return new LabResponse(labRunService.start(user, null, true));
  }

  // 새 대화 버튼·대화 선택 변경 시 시작한다. 이전 대화가 없으면 초기화에서도 호출한다.
  @PostMapping("/users/{user}/sessions")
  public LabResponse session(@PathVariable Long user, @RequestBody SessionRequest request) {
    Sessions entity = new Sessions();
    entity.setViewerId(request.actorUserId());
    return new LabResponse(labCloneService.start(user, entity, request.batchId()));
    }

  // 정보이용자 질문 폼의 전송 요청을 처리한다.
  @PostMapping("/users/{user}/questions")
  public LabResponse question(
    @PathVariable Long user, @Valid @RequestBody QuestionRequest request) {
      SessionMessages entity = new SessionMessages();
    entity.setSessionId(request.sessionId());
    entity.setUserText(request.question());
    return new LabResponse(labCloneService.answer(user, request.actorUserId(), entity));
  }

  // ------------------------------------------------------------------------------------------------------------------
  // 현재 lab.js에서 호출하지 않는 점검용 API
  // ------------------------------------------------------------------------------------------------------------------

  // 별도 점검 요청으로 모델 접근 권한을 확인한다. 현재 화면에 연결된 버튼은 없다.
  @PostMapping("/models/check")
  public List<String> checkModels() {
    return openAiLabClient.checkModels();
  }
}
