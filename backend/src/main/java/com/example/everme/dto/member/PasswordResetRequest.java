package com.example.everme.dto.member;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

import lombok.Data;

@Data
public class PasswordResetRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
}
