package com.example.everme.conversation.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

import lombok.Data;

@Data
public class ViewerConversationRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String ownerEmail;

    // 클론 식별자를 소유자 이메일로 해석하는 기능은 후속 이관 대상이다.
    private UUID cloneId;
}
