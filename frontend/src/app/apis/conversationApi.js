import api, { authenticatedFetch } from "./axios";
import { readOwnerReplyEvents } from "./ownerReplyStream.mjs";
import { readSpeechResponse } from "../../components/chat/pcmStreamPlayback.mjs";

export function connectOwnerVoiceInput(jwt, sdp) {
  return api.post("/api/owner/voice-input", sdp, {
    headers: { Authorization: `Bearer ${jwt}`, "Content-Type": "application/sdp" }, timeout: 55000,
  });
}

export function disconnectOwnerVoiceInput(jwt, id) {
  return api.delete(`/api/owner/voice-input/${encodeURIComponent(id)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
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
    const questions = Array.isArray(data) ? data.filter((item) => typeof item?.domain === "string" && typeof item?.text === "string" && item.text.trim()) : [];
    return questions;
  }).finally(() => pendingOwnerTopics.delete(jwt));
  pendingOwnerTopics.set(jwt, pending);
  return pending;
}

// 새 대화(conversationId 없음)는 서버가 답변 전에 대화방을 만들면 onSession({ id, topic })으로 알린다.
// 음성 턴은 저장 전에 준비된 첫 구간 음성을 onAudio(payload)로 먼저 넘긴다.
export function streamOwnerMessage(jwt, conversationId, content, selectedQuestion, requestId, signal, onDelta, voice = false, onSession, onAudio, onStatus) {
  const path = conversationId
    ? `/api/owner/${encodeURIComponent(conversationId)}/messages/stream`
    : "/api/owner/stream";
  return streamOwnerReply(jwt, "POST", `${path}?requestId=${encodeURIComponent(requestId)}&voice=${voice}`,
    { content, selectedQuestion }, requestId, signal, onDelta, onSession, onAudio, onStatus);
}

// 발언을 정정하고 새 답변을 스트리밍한다. 중단하면 null을 돌려준다.
export function correctOwnerMessage(jwt, conversationId, messageId, content, requestId, signal, onDelta, onStatus) {
  return streamOwnerReply(jwt, "PATCH",
    `/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}?requestId=${encodeURIComponent(requestId)}`,
    { content }, requestId, signal, onDelta, undefined, undefined, onStatus);
}

// 저장된 발언으로 답변을 다시 스트리밍한다. 중단하면 null을 돌려준다.
export function regenerateOwnerMessage(jwt, conversationId, messageId, requestId, signal, onDelta, onStatus) {
  return streamOwnerReply(jwt, "POST",
    `/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/regenerate?requestId=${encodeURIComponent(requestId)}`,
    undefined, requestId, signal, onDelta, undefined, undefined, onStatus);
}

async function streamOwnerReply(jwt, method, path, body, requestId, signal, onDelta, onSession, onAudio, onStatus) {
  if (signal?.aborted) return null;
  let finishCancellation;
  const cancellation = new Promise((resolve) => { finishCancellation = () => resolve(null); });
  signal?.addEventListener("abort", finishCancellation, { once: true });
  try {
    return await Promise.race([
      readOwnerReplyStream(jwt, method, path, body, requestId, signal, onDelta, onSession, onAudio, onStatus),
      cancellation,
    ]);
  } catch (failure) {
    if (signal?.aborted || failure?.name === "AbortError") return null;
    throw failure;
  } finally {
    signal?.removeEventListener("abort", finishCancellation);
  }
}

async function readOwnerReplyStream(jwt, method, path, body, requestId, signal, onDelta, onSession, onAudio, onStatus) {
  const headers = { Authorization: `Bearer ${jwt}`, Accept: "text/event-stream" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const response = await authenticatedFetch(`${api.defaults.baseURL}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (signal?.aborted) {
    // 최초 중단 요청이 스트림 등록보다 먼저 도착한 경우 서버에 다시 전달한다.
    void stopOwnerMessage(jwt, requestId).catch(() => {});
    void response.body?.cancel().catch(() => {});
    return null;
  }
  if (!response.ok) {
    const failure = await response.json().catch(() => ({}));
    throw new Error(failure.message ?? "메시지를 보내지 못했습니다.");
  }
  if (!response.body) throw new Error("스트리밍 응답을 읽을 수 없습니다.");
  return readOwnerReplyEvents(response.body, signal, onDelta, onSession, onAudio, onStatus);
}

export function stopOwnerMessage(jwt, requestId) {
  return api.post(`/api/owner/stream/${encodeURIComponent(requestId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

// 저장된 답변(segment를 주면 그 구간)의 음성을 TTS가 만드는 대로 받는다. { pcm, segmentCount, segmentEnd }를 돌려준다.
export async function getOwnerMessageAudio(jwt, conversationId, messageId, signal, segment) {
  const query = segment == null ? "" : `?segment=${encodeURIComponent(segment)}`;
  return readSpeechResponse(await authenticatedFetch(
    `${api.defaults.baseURL}/api/owner/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/audio${query}`,
    { headers: { Authorization: `Bearer ${jwt}`, Accept: "audio/pcm, application/json" }, signal }));
}

export function getOwnerConversation(jwt, conversationId, signal) {
  return api.get(`/api/owner/${conversationId}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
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
