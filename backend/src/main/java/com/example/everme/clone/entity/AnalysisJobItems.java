package com.example.everme.clone.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.analysis_job_items
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisJobItems {
    private Long id;
    private Long jobId;
    private Integer ordinal;
    // DB JSONB 값을 담는 JSON 문자열
    private String payload;
    // DB JSONB 값을 담는 JSON 문자열
    private String result;
    private String status;
    private String reason;
    private String kind;
}
