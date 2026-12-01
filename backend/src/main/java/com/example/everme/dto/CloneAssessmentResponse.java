package com.example.everme.dto;

import java.math.BigDecimal;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// 대시보드에 필요한 분류 코드와 충분성 점수만 반환한다.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CloneAssessmentResponse {
  private List<DomainScore> domains;

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class DomainScore {
    private String domain;
    private BigDecimal score;
  }
}
