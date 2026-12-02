package com.example.everme.dto.member;

import java.time.LocalDate;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class GoogleSignupRequest {
    @NotBlank @Size(max = 100) private String name;
    @NotNull @PastOrPresent private LocalDate birthDate;
    @NotBlank @Size(max = 100) private String nationality;
    @NotBlank @Pattern(regexp = "^(?:\\+[1-9][0-9]{6,14}|0[0-9 -]{8,14})$") private String phone;
    @NotBlank @Pattern(regexp = "male|female") private String gender;
    @AssertTrue private boolean termsAgreed;
    @AssertTrue private boolean privacyAgreed;
    @AssertTrue private boolean analysisAgreed;
    @AssertTrue private boolean cloneAgreed;
}
