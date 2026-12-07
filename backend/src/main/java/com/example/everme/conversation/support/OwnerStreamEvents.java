package com.example.everme.conversation.support;

import java.util.Map;
import java.util.UUID;

// 대화 실행 결과를 전달하며 HTTP·SSE 직렬화 방식에는 의존하지 않는다.
public interface OwnerStreamEvents {
  void ready(UUID requestId);
  void delta(String text);
  void audio(byte[] wav, int segmentCount);
  void audioError(String message);
  void done(Map<String, Object> result);
  void failed(String message);
  void complete();
}
