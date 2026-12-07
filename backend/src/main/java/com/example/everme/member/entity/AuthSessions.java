package com.example.everme.member.entity;

import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// public.auth_sessions
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AuthSessions {
  private UUID id;
  private String memberEmail;
  private UUID deviceId;
  private String userAgent;
  private String ipAddress;
  private OffsetDateTime createdAt;
  private OffsetDateTime expiresAt;
  private OffsetDateTime revokedAt;
}
