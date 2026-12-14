package com.example.everme.conversation.support;

import lombok.Value;

// 발급된 실시간 음성 통화의 소유자와 외부 통화 ID
@Value
public class VoiceInputCall {
    String email;
    String providerId;
}
