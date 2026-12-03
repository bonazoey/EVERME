package com.example.everme.dto.member;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class LoginConfirmRequest {
    @NotBlank
    @Size(max = 128)
    private String challenge;
    @NotBlank
    @Pattern(regexp = "[0-9]{6}")
    private String code;
}
