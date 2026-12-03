package com.example.everme.dto.owner;

import lombok.Data;

@Data
public class ConversationListRequest {
    private Integer page = 0;
    private Integer size = 20;

    public Integer getPage() { return page == null ? 0 : page; }
    public Integer getSize() { return size == null ? 20 : size; }
}
