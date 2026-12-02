package com.example.everme.lab.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

/** 클론 대화 시작 요청. 참조할 소유자 대화와 정보이용자를 지정한다. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SessionRequest {

  private Long batchId;
  private String viewerEmail;

}
