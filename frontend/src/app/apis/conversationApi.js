import api from "./axios";

export function connectOwnerRealtime(jwt, sdp) {
  return api.post("/api/owner/conversations/realtime", sdp, {
    headers: { Authorization: `Bearer ${jwt}`, "Content-Type": "application/sdp" }, timeout: 55000,
  });
}

export function disconnectOwnerRealtime(jwt, id) {
  return api.delete(`/api/owner/conversations/realtime/${encodeURIComponent(id)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function recognizeOwnerSpeech(jwt, conversationId, file, signal) {
  const form = new FormData();
  form.append("file", file);
  const path = conversationId
    ? `/api/owner/conversations/${encodeURIComponent(conversationId)}/speech-recognitions`
    : "/api/owner/conversations/speech-recognitions";
  return api.post(path, form, {
    headers: { Authorization: `Bearer ${jwt}` }, signal, timeout: 120000,
  });
}

export function getOwnerConversations(jwt, signal) {
  return api.get("/api/owner/conversations?size=100", {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function getOwnerTopics(jwt, signal) {
  return api.get("/api/owner/conversations/topics", {
    headers: { Authorization: `Bearer ${jwt}` }, signal, timeout: 120000,
  });
}

function ownerTopicsKey(jwt) {
  try {
    const payload = jwt.split(".")[1].replace(/-/g, "+").replace(/_/g, "/");
    const email = JSON.parse(atob(payload)).sub;
    return typeof email === "string" && email ? `everme.ownerTopics:${email}` : null;
  } catch {
    return null;
  }
}

export function cachedOwnerTopics(jwt) {
  const key = ownerTopicsKey(jwt);
  if (!key || typeof window === "undefined") return [];
  try {
    const questions = JSON.parse(localStorage.getItem(key) ?? "[]");
    return Array.isArray(questions) ? questions.filter((item) => typeof item === "string" && item.trim()).slice(0, 3) : [];
  } catch {
    return [];
  }
}

const pendingOwnerTopics = new Map();

export function refreshOwnerTopics(jwt) {
  if (pendingOwnerTopics.has(jwt)) return pendingOwnerTopics.get(jwt);
  // 로그인 준비와 새 대화 화면이 함께 요청해도 동일한 생성 결과를 사용한다.
  const pending = getOwnerTopics(jwt).then(({ data }) => {
    const questions = Array.isArray(data) ? data.filter((item) => typeof item === "string" && item.trim()).slice(0, 3) : [];
    const key = ownerTopicsKey(jwt);
    if (key && questions.length === 3 && typeof window !== "undefined") {
      try { localStorage.setItem(key, JSON.stringify(questions)); } catch { /* Browser storage may be unavailable. */ }
    }
    return questions;
  }).finally(() => pendingOwnerTopics.delete(jwt));
  pendingOwnerTopics.set(jwt, pending);
  return pending;
}

export function ensureOwnerTopics(jwt) {
  const cached = cachedOwnerTopics(jwt);
  return cached.length === 3 ? Promise.resolve(cached) : refreshOwnerTopics(jwt);
}

export function sendOwnerMessage(jwt, conversationId, content, selectedQuestion) {
  const path = conversationId
    ? `/api/owner/conversations/${conversationId}/messages`
    : "/api/owner/conversations";
  return api.post(path, { content, selectedQuestion }, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 120000,
  });
}

export async function streamOwnerMessage(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta) {
  if (signal?.aborted) return null;
  let finishCancellation;
  const cancellation = new Promise((resolve) => { finishCancellation = () => resolve(null); });
  signal?.addEventListener("abort", finishCancellation, { once: true });
  try {
    return await Promise.race([
      readOwnerMessageStream(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta),
      cancellation,
    ]);
  } catch (failure) {
    if (signal?.aborted || failure?.name === "AbortError") return null;
    throw failure;
  } finally {
    signal?.removeEventListener("abort", finishCancellation);
  }
}

async function readOwnerMessageStream(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta) {
  const path = conversationId
    ? `/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/stream`
    : "/api/owner/conversations/stream";
  const response = await fetch(`http://localhost:8080${path}?requestId=${encodeURIComponent(requestId)}`, {
    method: "POST",
    headers: { Authorization: `Bearer ${jwt}`, "Content-Type": "application/json", Accept: "text/event-stream" },
    body: JSON.stringify({ content, selectedQuestion }),
  });
  if (signal?.aborted) {
    // 최초 중단 요청이 스트림 등록보다 먼저 도착한 경우 서버에 다시 전달한다.
    void stopOwnerMessage(jwt, requestId).catch(() => {});
    void response.body?.cancel().catch(() => {});
    return null;
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.message ?? "메시지를 보내지 못했습니다.");
  }
  if (!response.body) throw new Error("스트리밍 응답을 읽을 수 없습니다.");
  const reader = response.body.getReader();
  // fetch를 실패시키지 않고 응답 스트림만 정상 종료한다.
  const cancelReader = () => { void reader.cancel().catch(() => {}); };
  signal?.addEventListener("abort", cancelReader, { once: true });
  // read()와 별개로 거절되는 closed Promise도 사용자 취소 시 처리한다.
  void reader.closed.catch(() => {});
  const decoder = new TextDecoder();
  let buffer = "";
  let completed;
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
        if (type === "delta") onDelta(payload.text);
        if (type === "error") throw new Error(payload.message);
        if (type === "done") {
          completed = payload;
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

export function stopOwnerMessage(jwt, requestId) {
  return api.post(`/api/owner/conversations/stream/${encodeURIComponent(requestId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function getOwnerMessageAudio(jwt, conversationId, messageId, signal) {
  return api.get(`/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/audio`, {
    headers: { Authorization: `Bearer ${jwt}` }, responseType: "blob", signal, timeout: 100000,
  });
}

export function stopOwnerMessageAudio(jwt, conversationId, messageId) {
  return api.post(`/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function getOwnerConversation(jwt, conversationId, signal) {
  return api.get(`/api/owner/conversations/${conversationId}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function correctOwnerMessage(jwt, conversationId, messageId, content) {
  return api.patch(`/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}`,
    { content }, { headers: { Authorization: `Bearer ${jwt}` }, timeout: 120000 });
}

export function regenerateOwnerMessage(jwt, conversationId, messageId) {
  return api.post(`/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/regenerate`,
    {}, { headers: { Authorization: `Bearer ${jwt}` }, timeout: 120000 });
}

export function deleteOwnerMessage(jwt, conversationId, messageId) {
  return api.delete(`/api/owner/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}`,
    { headers: { Authorization: `Bearer ${jwt}` } });
}

export function renameOwnerConversation(jwt, conversationId, title) {
  return api.patch(`/api/owner/conversations/${encodeURIComponent(conversationId)}`, { title }, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function deleteOwnerConversation(jwt, conversationId) {
  return api.delete(`/api/owner/conversations/${encodeURIComponent(conversationId)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}
