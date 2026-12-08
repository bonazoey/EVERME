package com.example.everme.access.dto;

import lombok.Data;
import jakarta.validation.constraints.NotBlank;

@Data
public class InvitationResponseRequest {
    // ACCEPT(수락) 또는 REJECT(거절)
    @NotBlank
    private String decision;
}
