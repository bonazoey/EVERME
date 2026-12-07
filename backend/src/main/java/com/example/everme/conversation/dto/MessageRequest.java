package com.example.everme.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import lombok.Data;

@Data
public class MessageRequest {
    @NotBlank
    @Size(max = 8000)
    private String content;
    @Size(max = 500)
    private String selectedQuestion;
}
