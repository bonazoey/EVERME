package com.example.everme.member.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class GoogleConnectionDeleteRequest {
    @NotBlank
    private String password;
}
