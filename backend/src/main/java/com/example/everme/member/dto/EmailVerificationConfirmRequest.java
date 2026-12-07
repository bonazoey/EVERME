package com.example.everme.member.dto;

import lombok.ToString;

import lombok.Data;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

@Data
public class EmailVerificationConfirmRequest {
    @NotBlank @Email
    @Size(max = 254)
    private String email;
    @ToString.Exclude
    @NotBlank @Pattern(regexp = "[0-9]{6}")
    private String code;
}
