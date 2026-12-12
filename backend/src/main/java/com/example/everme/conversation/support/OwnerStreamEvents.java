package com.example.everme.conversation.support;

import java.util.Map;
import java.util.UUID;

// 대화 실행 결과를 전달하며 HTTP·SSE 직렬화 방식에는 의존하지 않는다.
public interface OwnerStreamEvents {
  void ready(UUID requestId);
  // 새 대화의 첫 발언으로 대화방을 만들었음을 알린다(답변 생성 전).
  void session(Long sessionId, String topic);
  void delta(String text);
  // 첫 음성 구간과 전체 구간 수, 첫 구간이 끝나는 답변 글자 위치(화면 글을 음성에 맞춰 보여 줄 때 쓴다)를 보낸다.
  void audio(byte[] wav, int segmentCount, int segmentEnd);
  void audioError(String message);
  void done(Map<String, Object> result);
  void failed(String message);
  void complete();
}
