package com.example.everme.member.support;

import com.example.everme.member.entity.Member;
import com.example.everme.member.service.JwtService;
import com.example.everme.member.service.MemberService;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

// 일반 API의 인증 회원을 확인한다. 요청 본문에서 인증 주체를 받지 않는다.
@Component
public class ApiMemberContext {

  private final JwtService jwtService;
  private final MemberService memberService;

  public ApiMemberContext(JwtService jwtService, MemberService memberService) {
    this.jwtService = jwtService;
    this.memberService = memberService;
  }

  // JWT 서명·만료와 DB 회원 활성 상태를 함께 확인한다.
  public String requireAuthenticatedEmail(String authorization) {
    if (authorization == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다.");
    }
    String email;
    try {
      email = jwtService.requireAccessTokenEmail(authorization);
    }catch(ExpiredJwtException  exception){
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "인증 정보가 만료되었습니다."); 
    }catch (JwtException | IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "유효하지 않은 인증 정보입니다.");
    }
    Member member = memberService.getMember(email);
    if (member == null || !member.getIsActive()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "활성 회원을 찾을 수 없습니다.");
    }
    return email;
  }

}
