package com.example.everme.lab.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 정보이용자가 지정한 클론 대화 세션에 보내는 질문 요청. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuestionRequest {

    private @NotNull Long sessionId;
    private @NotBlank @Size(max = 4000) String question;
    private String viewerEmail;

}
