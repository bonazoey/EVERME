package com.example.everme.entity;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.clone_assessment_domains
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CloneAssessmentDomains {
  private Long id;
  private Long assessmentId;
  // DB enum 값
  private String domain;
  private BigDecimal score;
  private Integer coveredElementCount;
  private Map<String, Object> criterionResults;
  private List<Object> evidence;
  private String explanation;
  private List<Object> missingInformation;
}
