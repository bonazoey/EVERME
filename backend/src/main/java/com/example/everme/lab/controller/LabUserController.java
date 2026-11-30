package com.example.everme.lab.controller;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.lab.entity.Users;
import com.example.everme.lab.service.LabUserService.UserCreation;
import com.example.everme.lab.dto.UserRequest;
import com.example.everme.lab.dto.UserCreatedResponse;
import com.example.everme.lab.service.LabUserService;
import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabUserController {
  private final LabUserService users;

  public LabUserController(LabUserService users) {
    this.users = users;
  }

  // 화면 진입 및 사용자 생성 후 테스트 사용자 목록을 조회한다.
  @GetMapping("/users")
  public List<LabQueryResponse.User> users() {
    return users.users();
  }

  // 사용자 생성 폼에서 이름·인물 설정을 전송한다.
  @PostMapping("/users")
  public UserCreatedResponse create(@Valid @RequestBody UserRequest request) {
    Users entity = new Users();
    entity.setName(request.getName());
    UserCreation result = users.createUser(entity, request.getSeed());
    Users created = result.user();
    return new UserCreatedResponse(created.getId().toString(), created.getName(), result.metrics());
  }
}
