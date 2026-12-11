export async function readOwnerReplyEvents(body, signal, onDelta, onSession) {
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
        if (type === "delta") onDelta(payload.text);
        if (type === "audio") initialAudio = payload;
        if (type === "audio_error") initialAudio = { error: payload.message };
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
    signal?.removeEventListener("abort", cancelReader);
    reader.releaseLock();
  }
}
