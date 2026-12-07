package com.example.everme.conversation.support;

import lombok.Value;

// 재사용 가능한 음성 연결을 사용자·목소리 기준으로 구분하는 키
@Value
public class AudioConnectionKey {
    String email;
    String voice;
}
