package com.example.everme.member.dto;

import com.example.everme.member.support.EmailNormalizer;

import lombok.ToString;

import lombok.Data;
import java.time.LocalDate;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Data
public class SignupRequest {
    @ToString.Exclude
    @NotBlank
    @Size(max = 128)
    private String verificationToken;
    //사용자 이름
    @NotBlank
    @Size(max = 100)
    private String name;
    //사용자 아이디 
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    // 생년월일
    @NotNull
    @PastOrPresent
    private LocalDate birthDate;
    // 국적
    @NotBlank
    @Size(max = 100)
    private String nationality;
    // 전화번호
    @NotBlank
    @Pattern(regexp = "^(?:\\+[1-9][0-9]{6,14}|0[0-9 -]{8,14})$")
    private String phone;
    // 성별
    @NotBlank
    @Pattern(regexp = "male|female")
    private String gender;
    //사용자 비밀번호
    @ToString.Exclude
    @NotBlank
    @Size(min = 8, max = 72)
    @Pattern(regexp = "(?s)^(?=.*[a-zA-Z])(?=.*[0-9]).*$")
    private String password;

    // 이메일은 회원 ID이므로 공백을 지우고 소문자로 맞춰 받는다.
    public void setEmail(String email) {
        this.email = EmailNormalizer.normalize(email);
    }
}
