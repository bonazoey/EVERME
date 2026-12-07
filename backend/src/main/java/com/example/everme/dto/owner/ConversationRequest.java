package com.example.everme.dto.owner;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ConversationRequest {
    @NotNull
    private Long conversationId;
}
