package com.example.everme.member.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TwoFactorSettingsRequest {
    @NotNull
    private Boolean enabled;
}
