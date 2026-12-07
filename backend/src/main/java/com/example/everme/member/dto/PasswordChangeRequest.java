package com.example.everme.member.dto;

import lombok.ToString;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;

import lombok.Data;

@Data
public class PasswordChangeRequest {
    @ToString.Exclude
    @NotBlank
    @Size(max = 128)
    private String token;
    @ToString.Exclude
    @NotBlank
    @Size(min = 8, max = 72)
    @Pattern(regexp = "(?s)^(?=.*[a-zA-Z])(?=.*[0-9]).*$")
    private String newPassword;
}
