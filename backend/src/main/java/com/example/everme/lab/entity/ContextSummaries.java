package com.example.everme.lab.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_lab.context_summaries
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ContextSummaries {
  private Long id;

  private Long sessionId;

  // 구간 k는 pair_no (k-1)*20+1부터 k*20까지의 완료 20쌍
  private Integer segmentNo;

  private Long startMessageId;

  private Long endMessageId;

  // 해당 구간의 독립 문맥 요약. embedding 없음
  private String content;

  private OffsetDateTime createdAt;
}
