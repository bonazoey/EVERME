package com.example.everme.dto.member;

import lombok.ToString;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class AccountRecoveryConfirmRequest {
    @NotBlank
    @Size(max = 128)
    @ToString.Exclude
    private String token;
}
