package com.example.everme.conversation.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.Data;

@Data
public class ConversationStreamRequest {
    private Long conversationId;
    @NotNull
    private UUID requestId;
    private Boolean voice = false;

    public Boolean getVoice() { return Boolean.TRUE.equals(voice); }
}
