package com.example.everme.conversation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import lombok.Data;

@Data
public class TitleRequest {
    @NotBlank
    @Size(max = 1000)
    private String title;
}
