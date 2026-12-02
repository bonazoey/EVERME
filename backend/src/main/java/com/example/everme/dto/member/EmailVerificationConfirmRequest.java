package com.example.everme.dto.member;

import lombok.ToString;

import lombok.Data;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@Data
public class EmailVerificationConfirmRequest {
    @NotBlank @Email
    private String email;
    @ToString.Exclude
    @NotBlank @Pattern(regexp = "[0-9]{6}")
    private String code;
}
