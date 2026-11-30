package com.example.everme.lab.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import jakarta.validation.constraints.Size;

/** 대화 생성과 자동 실행에 사용할 주제 요청. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TopicRequest {

  private @Size(max = 1000) String topic;

}
