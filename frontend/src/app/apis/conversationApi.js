import api from "./axios";

export function getOwnerConversations(jwt, signal) {
  return api.get("/owner?size=100", {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function sendOwnerMessage(jwt, conversationId, content) {
  const path = conversationId
    ? `/owner/${conversationId}/messages`
    : "/owner";
  return api.post(path, { content }, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 120000,
  });
}

export function getOwnerConversation(jwt, conversationId, signal) {
  return api.get(`/owner/${conversationId}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}
