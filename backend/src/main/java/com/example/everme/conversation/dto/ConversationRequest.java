package com.example.everme.conversation.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ConversationRequest {
    @NotNull
    private Long conversationId;
}
