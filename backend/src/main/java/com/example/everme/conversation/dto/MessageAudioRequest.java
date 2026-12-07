package com.example.everme.conversation.dto;

import jakarta.validation.constraints.Min;
import lombok.Data;

@Data
public class MessageAudioRequest {
    @Min(0)
    private Integer segment;
}
