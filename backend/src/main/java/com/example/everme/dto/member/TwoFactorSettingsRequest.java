package com.example.everme.dto.member;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class TwoFactorSettingsRequest {
    @NotNull
    private Boolean enabled;
}
