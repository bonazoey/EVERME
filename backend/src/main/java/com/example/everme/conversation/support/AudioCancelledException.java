package com.example.everme.conversation.support;

// 사용자의 중단 요청이나 연결 종료로 음성 생성 작업이 취소됐음을 알리는 예외
public class AudioCancelledException extends RuntimeException {
}
