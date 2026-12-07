package com.example.everme.access.dto;

import lombok.Data;

@Data
public class InvitationResponseRequest {
    // ACCEPT(수락) 또는 REJECT(거절)
    @jakarta.validation.constraints.NotBlank
    private String decision;
}
