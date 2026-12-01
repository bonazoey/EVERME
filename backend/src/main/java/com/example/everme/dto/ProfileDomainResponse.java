package com.example.everme.dto;

import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// 본인 성향 분류의 요소 이름과 누적 점수만 공개한다. 미확인 점수는 NULL이다.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileDomainResponse {
  private String domain;
  private List<Element> elements;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Element {
    private String code;
    private String label;
    private BigDecimal score;
  }
}
