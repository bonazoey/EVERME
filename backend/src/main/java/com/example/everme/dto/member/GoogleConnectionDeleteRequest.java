package com.example.everme.dto.member;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class GoogleConnectionDeleteRequest {
    @NotBlank
    private String password;
}
