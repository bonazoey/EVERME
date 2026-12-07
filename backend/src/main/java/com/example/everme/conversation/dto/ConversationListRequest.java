package com.example.everme.conversation.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import lombok.Data;

@Data
public class ConversationListRequest {
    @Min(0)
    private Integer page = 0;
    @Min(1)
    @Max(100)
    private Integer size = 20;

    public Integer getPage() { return page == null ? 0 : page; }
    public Integer getSize() { return size == null ? 20 : size; }
}
