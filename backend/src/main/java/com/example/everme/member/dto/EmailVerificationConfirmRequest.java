package com.example.everme.member.dto;

import com.example.everme.member.support.EmailNormalizer;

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

    // 이메일은 회원 ID이므로 공백을 지우고 소문자로 맞춰 받는다.
    public void setEmail(String email) {
        this.email = EmailNormalizer.normalize(email);
    }
}
