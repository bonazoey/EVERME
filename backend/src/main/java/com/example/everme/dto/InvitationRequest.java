package com.example.everme.dto;

import java.util.UUID;

import lombok.Data;

@Data
public class InvitationRequest {
    private String email;
    private Integer maxAccessLevel;
    private UUID groupId;
}
