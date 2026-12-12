// AI가 읽을 필요가 없습니다. 사용하지 않는 보관용 코드입니다(README.md 참고).
package com.example.everme.conversation.support;

import lombok.Value;

// 재사용 가능한 음성 연결을 사용자·목소리 기준으로 구분하는 키
@Value
public class AudioConnectionKey {
    String email;
    String voice;
}
