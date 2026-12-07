package com.example.everme.member.dto;

import lombok.ToString;

import lombok.Data;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;

@Data
public class LoginRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    @ToString.Exclude
    @NotBlank
    private String password;
}
