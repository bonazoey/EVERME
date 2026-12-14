package com.example.everme.conversation.support;

import java.util.Map;
import java.util.UUID;

// 대화 실행 결과를 전달하며 HTTP·SSE 직렬화 방식에는 의존하지 않는다.
public interface OwnerStreamEvents {
  void ready(UUID requestId);
  // 새 대화의 첫 발언으로 대화방을 만들었음을 알린다(답변 생성 전).
  void session(Long sessionId, String topic);
  // 답변 진행 단계(stage·steps·elapsedMs)가 바뀌었음을 알린다(AnswerSteps.progress 모양).
  void status(Map<String, Object> progress);
  void delta(String text);
  // 첫 음성 구간의 PCM(24kHz·16bit·모노) 조각을 만들어지는 대로 보낸다. 저장을 기다리지 않는다.
  // segmentEnd는 첫 구간이 끝나는 답변 글자 위치다(화면 글을 음성에 맞춰 보여 줄 때 쓴다).
  void audioChunk(byte[] pcm, int segmentEnd);
  // 첫 구간 음성을 모두 보냈다.
  void audioEnd();
  // 저장 후 확정된 전체 구간 수를 알린다. 두 번째 구간부터는 저장된 답변으로 불러온다.
  void audioSegments(int segmentCount);
  void audioError(String message);
  void done(Map<String, Object> result);
  void failed(String message);
  void complete();
}
