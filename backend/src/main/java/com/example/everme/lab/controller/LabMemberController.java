package com.example.everme.lab.controller;

import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.entity.Member;
import com.example.everme.lab.service.LabMemberService.MemberCreation;
import com.example.everme.lab.dto.MemberRequest;
import com.example.everme.lab.dto.MemberCreatedResponse;
import com.example.everme.lab.service.LabMemberService;
import jakarta.validation.Valid;

@RestController
@Profile("clone-lab")
@RequestMapping("/api/lab")
public class LabMemberController {
  private final LabMemberService members;

  public LabMemberController(LabMemberService members) {
    this.members = members;
  }

  // 화면 진입 및 사용자 생성 후 테스트 사용자 목록을 조회한다.
  @GetMapping("/members")
  public List<LabQueryResponse.Member> members() {
    return members.members();
  }

  // 사용자 생성 폼에서 이름·인물 설정을 전송한다.
  @PostMapping("/members")
  public MemberCreatedResponse create(@Valid @RequestBody MemberRequest request) {
    Member entity = new Member();
    entity.setEmail(request.getEmail());
    entity.setName(request.getName());
    MemberCreation result = members.createMember(entity, request.getSeed());
    Member created = result.getMember();
    return new MemberCreatedResponse(created.getEmail(), created.getName(), result.metrics());
  }
}
