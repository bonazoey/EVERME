package com.example.everme.conversation.support;

import java.util.UUID;
import lombok.Value;

// 진행 중인 음성 생성 작업을 사용자·대화·메시지·요청 기준으로 구분하는 키
@Value
public class AudioKey {
    String email;
    Long conversationId;
    Long messageId;
    UUID requestId;

    public AudioKey(String email, Long conversationId, Long messageId, UUID requestId) {
        this.email = email;
        this.conversationId = conversationId;
        this.messageId = messageId;
        this.requestId = requestId;
    }

    public AudioKey(String email, Long conversationId, Long messageId) {
        this(email, conversationId, messageId, null);
    }
}
