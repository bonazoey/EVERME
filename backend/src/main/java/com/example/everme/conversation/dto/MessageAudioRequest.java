package com.example.everme.conversation.dto;

import jakarta.validation.constraints.Min;
import lombok.Data;

// 답변 음성 조회의 쿼리 옵션. 대화방·메시지 ID는 컨트롤러가 경로에서 받는다.
@Data
public class MessageAudioRequest {
    // 읽을 음성 구간 번호. 없으면 답변 전체를 한 구간으로 읽는다.
    @Min(0)
    private Integer segment;
}
