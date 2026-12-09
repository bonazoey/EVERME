package com.example.everme.conversation.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import lombok.Data;

// 스트리밍 메시지 전송의 쿼리 옵션. 대화방 ID는 컨트롤러가 경로에서 받는다.
@Data
public class ConversationStreamRequest {
    @NotNull
    private UUID requestId;
    private Boolean voice = false;

    public Boolean getVoice() { return Boolean.TRUE.equals(voice); }
}
