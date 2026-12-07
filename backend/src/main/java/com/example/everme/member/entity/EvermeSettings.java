package com.example.everme.member.entity;

import java.time.OffsetDateTime;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.everme_settings
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvermeSettings {
    private Long id;
    private String memberEmail;
    private String voiceCode;
    private OffsetDateTime updatedAt;
}
