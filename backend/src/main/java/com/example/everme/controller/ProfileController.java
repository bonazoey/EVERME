package com.example.everme.controller;

import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.ApiResponse;
import com.example.everme.service.ProfileService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

// 회원 기본정보와 구분해 로그인 회원의 누적 성향 점수를 조회한다.
@RestController
@RequestMapping("/api/me/analysis/profile")
public class ProfileController {
  private final ApiMemberContext members;
  private final ObjectProvider<ProfileService> profiles;

  public ProfileController(ApiMemberContext members, ObjectProvider<ProfileService> profiles) {
    this.members = members;
    this.profiles = profiles;
  }

  // 요청에서 회원 이메일을 받지 않고 JWT의 소유자 프로필만 조회한다.
  @GetMapping
  public ApiResponse profile(@RequestHeader(value = "Authorization", required = false) String authorization) {
    String email = members.email(authorization);
    ProfileService service = profiles.getIfAvailable();
    if (service == null) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "분석 프로필 서비스 이관이 필요합니다.");
    }
    return new ApiResponse(service.snapshot(email));
  }
}
