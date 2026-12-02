package com.example.everme.dto.member;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SettingsRequest {
    @Pattern(regexp = "alloy|ash|ballad|coral|echo|sage|shimmer|verse|marin|cedar")
    private String voice;
    @Size(min = 1, max = 5000)
    private String personalityPrompt;
}
