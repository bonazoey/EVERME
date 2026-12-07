package com.example.everme.dto.owner;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ConversationMessageRequest {
    @NotNull
    private Long conversationId;
    @NotNull
    private Long messageId;
}
