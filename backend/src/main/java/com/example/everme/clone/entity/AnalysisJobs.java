package com.example.everme.clone.entity;

import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.analysis_jobs
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisJobs {
    private Long id;
    private String ownerEmail;
    private String status;
    private Integer analysisTotal;
    private Integer assessmentTotal;
    private Integer remainder;
    private Boolean followUp;
    private Long revision;
    private UUID analysisToken;
    private OffsetDateTime analysisUntil;
    private UUID assessmentToken;
    private OffsetDateTime assessmentUntil;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
}
