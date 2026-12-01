package com.example.everme.lab.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.util.Map;

// 기존 생성 응답의 문자열 ID와 모델 사용량을 유지한다.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MemberCreatedResponse {

  private String email;
  private String name;
  private Map<String, Object> metrics;

}
