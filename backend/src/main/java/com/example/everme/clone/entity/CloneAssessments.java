package com.example.everme.clone.entity;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_assessments
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CloneAssessments {
    private Long id;
    private Long assessmentItemId;
    private String memberEmail;
    private Long sourceProfileVersion;
    private String policyVersion;
    // DB enum 값
    private String status;
    private BigDecimal overallReadinessScore;
    private BigDecimal reproductionScore;
    private Integer evaluatedCaseCount;
    private Map<String, Object> inputSnapshot;
    private Map<String, Object> metrics;
    private String errorCode;
    private OffsetDateTime createdAt;
    private OffsetDateTime completedAt;
}
