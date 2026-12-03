import api, { authenticatedFetch } from "./axios";
import { readOwnerReplyEvents } from "./ownerReplyStream.mjs";

export function connectOwnerRealtime(jwt, sdp) {
  return api.post("/api/owner/realtime", sdp, {
    headers: { Authorization: `Bearer ${jwt}`, "Content-Type": "application/sdp" }, timeout: 55000,
  });
}

export function disconnectOwnerRealtime(jwt, id) {
  return api.delete(`/api/owner/realtime/${encodeURIComponent(id)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function recognizeOwnerSpeech(jwt, conversationId, file, signal) {
  const form = new FormData();
  form.append("file", file);
  const path = conversationId
    ? `/api/owner/${encodeURIComponent(conversationId)}/speech`
    : "/api/owner/speech";
  return api.post(path, form, {
    headers: { Authorization: `Bearer ${jwt}` }, signal, timeout: 120000,
  });
}

export function getOwnerConversations(jwt, signal) {
  return api.get("/api/owner?size=100", {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function getOwnerTopics(jwt, signal) {
  return api.get("/api/owner/topics", {
    headers: { Authorization: `Bearer ${jwt}` }, signal, timeout: 120000,
  });
}

const pendingOwnerTopics = new Map();

export function refreshOwnerTopics(jwt) {
  if (pendingOwnerTopics.has(jwt)) return pendingOwnerTopics.get(jwt);
  // 동시에 발생한 요청만 공유하고 완료된 결과는 저장하지 않는다.
  const pending = getOwnerTopics(jwt).then(({ data }) => {
    const questions = Array.isArray(data) ? data.filter((item) => typeof item === "string" && item.trim()).slice(0, 3) : [];
    return questions;
  }).finally(() => pendingOwnerTopics.delete(jwt));
  pendingOwnerTopics.set(jwt, pending);
  return pending;
}

export function sendOwnerMessage(jwt, conversationId, content, selectedQuestion) {
  const path = conversationId
    ? `/api/owner/${conversationId}/messages`
    : "/api/owner";
  return api.post(path, { content, selectedQuestion }, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 120000,
  });
}

export async function streamOwnerMessage(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta, voice = false) {
  if (signal?.aborted) return null;
  let finishCancellation;
  const cancellation = new Promise((resolve) => { finishCancellation = () => resolve(null); });
  signal?.addEventListener("abort", finishCancellation, { once: true });
  try {
    return await Promise.race([
      readOwnerMessageStream(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta, voice),
      cancellation,
    ]);
  } catch (failure) {
    if (signal?.aborted || failure?.name === "AbortError") return null;
    throw failure;
  } finally {
    signal?.removeEventListener("abort", finishCancellation);
  }
}

async function readOwnerMessageStream(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta, voice) {
  const path = conversationId
    ? `/api/owner/${encodeURIComponent(conversationId)}/messages/stream`
    : "/api/owner/stream";
  const response = await authenticatedFetch(`${api.defaults.baseURL}${path}?requestId=${encodeURIComponent(requestId)}&voice=${voice}`, {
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
  return readOwnerReplyEvents(response.body, signal, onDelta);
}

export function stopOwnerMessage(jwt, requestId) {
  return api.post(`/api/owner/stream/${encodeURIComponent(requestId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function getOwnerMessageAudio(jwt, conversationId, messageId, signal, segment) {
  return api.get(`/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/audio`, {
    headers: { Authorization: `Bearer ${jwt}` }, responseType: "blob", signal, timeout: 100000,
    params: segment == null ? undefined : { segment },
  });
}

export function stopOwnerMessageAudio(jwt, conversationId, messageId) {
  return api.post(`/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function getOwnerConversation(jwt, conversationId, signal) {
  return api.get(`/api/owner/${conversationId}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function correctOwnerMessage(jwt, conversationId, messageId, content) {
  return api.patch(`/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}`,
    { content }, { headers: { Authorization: `Bearer ${jwt}` }, timeout: 120000 });
}

export function regenerateOwnerMessage(jwt, conversationId, messageId) {
  return api.post(`/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/regenerate`,
    {}, { headers: { Authorization: `Bearer ${jwt}` }, timeout: 120000 });
}

export function deleteOwnerMessage(jwt, conversationId, messageId) {
  return api.delete(`/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}`,
    { headers: { Authorization: `Bearer ${jwt}` } });
}

export function renameOwnerConversation(jwt, conversationId, title) {
  return api.patch(`/api/owner/${encodeURIComponent(conversationId)}`, { title }, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

export function deleteOwnerConversation(jwt, conversationId) {
  return api.delete(`/api/owner/${encodeURIComponent(conversationId)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}
