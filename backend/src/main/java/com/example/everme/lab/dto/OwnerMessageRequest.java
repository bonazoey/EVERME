package com.example.everme.lab.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 소유자가 새 대화 또는 기존 대화에 직접 입력하는 메시지 요청. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OwnerMessageRequest {

  private Long batchId;
  private @Size(max = 1000) String topic;
  private @NotBlank @Size(max = 8000) String content;

}
