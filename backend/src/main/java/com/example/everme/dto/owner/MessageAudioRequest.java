package com.example.everme.dto.owner;

import jakarta.validation.constraints.Min;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class MessageAudioRequest extends ConversationMessageRequest {
    @Min(0)
    private Integer segment;
}
