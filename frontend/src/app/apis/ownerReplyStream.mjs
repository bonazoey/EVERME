import { createPcmStream } from "../../components/chat/pcmStreamPlayback.mjs";

// onAudio({ segmentEnd, stream }): 첫 구간 음성의 첫 조각이 오면 저장을 기다리지 않고 바로 재생할 수 있게
// 조각 스트림을 넘긴다. 전체 구간 수는 저장 후 audio_segments 이벤트로 오며 완료 결과의 initialAudio에 합친다.
// onStatus({ stage, steps, elapsedMs }): 검색·원문 읽기·답변 작성 같은 진행 단계가 바뀔 때마다 받는다.
export async function readOwnerReplyEvents(body, signal, onDelta, onSession, onAudio, onStatus) {
  const reader = body.getReader();
  // fetch를 실패시키지 않고 응답 스트림만 정상 종료한다.
  const cancelReader = () => { void reader.cancel().catch(() => {}); };
  signal?.addEventListener("abort", cancelReader, { once: true });
  // read()와 별개로 거절되는 closed Promise도 사용자 취소 시 처리한다.
  void reader.closed.catch(() => {});
  const decoder = new TextDecoder();
  let buffer = "";
  let completed;
  let initialAudio;
  let audioStream;
  try {
    while (true) {
      const { value, done } = await reader.read();
      buffer = (buffer + decoder.decode(value, { stream: !done })).replace(/\r\n/g, "\n");
      let boundary;
      while ((boundary = buffer.indexOf("\n\n")) !== -1) {
        const frame = buffer.slice(0, boundary);
        buffer = buffer.slice(boundary + 2);
        const type = frame.split("\n").find((line) => line.startsWith("event:"))?.slice(6).trim();
        const data = frame.split("\n").filter((line) => line.startsWith("data:")).map((line) => line.slice(5).trimStart()).join("\n");
        if (!data) continue;
        const payload = JSON.parse(data);
        if (signal?.aborted) return null;
        if (type === "session") onSession?.(payload);
        if (type === "status") onStatus?.(payload);
        if (type === "delta") onDelta(payload.text);
        if (type === "audio_chunk") {
          if (!audioStream) {
            audioStream = createPcmStream();
            initialAudio = { streamed: true, segmentEnd: payload.segmentEnd };
            onAudio?.({ segmentEnd: payload.segmentEnd, stream: audioStream });
          }
          audioStream.push(Uint8Array.from(atob(payload.pcm), (character) => character.charCodeAt(0)));
        }
        if (type === "audio_end") audioStream?.end();
        if (type === "audio_segments" && initialAudio) initialAudio = { ...initialAudio, segmentCount: payload.segmentCount };
        if (type === "audio_error") {
          audioStream?.fail(new Error(payload.message));
          initialAudio = { error: payload.message };
        }
        if (type === "error") throw new Error(payload.message);
        if (type === "done") {
          completed = initialAudio ? { ...payload, initialAudio } : payload;
          void reader.cancel().catch(() => {});
          return completed;
        }
      }
      if (done) break;
    }
    if (signal?.aborted) return null;
    if (!completed) throw new Error("응답이 완료되지 않았습니다.");
    return completed;
  } finally {
    // 첫 구간 음성을 끝까지 받지 못하고 끝났으면(오류·중단) 재생도 멈추게 한다.
    audioStream?.fail(new Error("답변 음성을 끝까지 받지 못했습니다."));
    signal?.removeEventListener("abort", cancelReader);
    reader.releaseLock();
  }
}
