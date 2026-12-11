package com.example.everme.member.dto;

import com.example.everme.member.support.EmailNormalizer;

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

    // 이메일은 회원 ID이므로 공백을 지우고 소문자로 맞춰 받는다.
    public void setEmail(String email) {
        this.email = EmailNormalizer.normalize(email);
    }
}
