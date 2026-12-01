import api from "./axios";

export function getOwnerConversations(jwt, signal) {
  return api.get("/api/owner/conversations?size=100", {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function sendOwnerMessage(jwt, conversationId, content) {
  const path = conversationId
    ? `/api/owner/conversations/${conversationId}/messages`
    : "/api/owner/conversations";
  return api.post(path, { content }, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 120000,
  });
}

export function getOwnerConversation(jwt, conversationId, signal) {
  return api.get(`/api/owner/conversations/${conversationId}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}
