package com.example.everme.conversation.support;

import lombok.Value;

// 검증 완료 음성을 사용자·목소리·원문 기준으로 재사용하기 위한 캐시 키
@Value
public class AudioCacheKey {
    String email;
    String voice;
    String text;
}
