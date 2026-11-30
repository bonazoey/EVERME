package com.example.everme.dto;

import lombok.Data;

@Data
public class MessageRequest {
    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Size(max = 8000)
    private String content;
}
