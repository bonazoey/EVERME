package com.example.everme.support;

import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.entity.CloneAssessments;
import java.util.List;

// 전체 평가와 해당 평가의 분류별 결과를 묶은 내부 업무 결과다.
public record CloneAssessmentResult(CloneAssessments assessment, List<CloneAssessmentDomains> domains) {}
