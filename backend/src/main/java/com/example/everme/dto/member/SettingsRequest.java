package com.example.everme.dto.member;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class SettingsRequest {
    @NotBlank
    @Pattern(regexp = "alloy|ash|ballad|coral|echo|sage|shimmer|verse|marin|cedar")
    private String voice;
}
