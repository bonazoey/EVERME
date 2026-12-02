import api from "./axios";

// AI 대변인 답변은 검색·생성 시간이 길어 기본 제한시간보다 넉넉하게 기다린다.
const ANSWER_TIMEOUT = 120000;

// 소유자 이메일로 새 대변인 대화를 시작한다.
export function createViewerConversation(ownerEmail) {
  return api.post("/api/viewer/conversations", { ownerEmail });
}

// 로그인 이용자의 대변인 대화 목록을 마지막 질문 순으로 조회한다. 권한이 철회된 클론과의 대화는 포함하지 않는다.
// 새로고침 직후 공통 인증 헤더가 설정되기 전에도 불릴 수 있어 토큰을 직접 붙인다(소유자 대화 목록과 같은 방식).
export function getViewerConversations(jwt, signal) {
  return api.get("/api/viewer/conversations", {
    headers: { Authorization: `Bearer ${jwt}` },
    signal,
  });
}

// 대변인 대화 목록·새 대화의 사이드바 제목: 여러 클론과 대화해도 구분되도록 클론 이름을 앞에 붙인다.
export function viewerConversationTitle(ownerName, question) {
  return `${ownerName} · ${question.slice(0, 30)}`;
}

// 대화 ID로 대변인 대화 이력을 조회한다.
export function getViewerConversation(conversationId) {
  return api.get(`/api/viewer/conversations/${conversationId}`);
}

// 선택한 클론과의 가장 최근 대변인 대화 이력을 조회한다.
export function getCurrentViewerConversation(ownerEmail) {
  return api.get("/api/viewer/conversations/current", { params: { ownerEmail } });
}

// 대변인에게 질문을 보내고 답변·근거를 받는다.
export function sendViewerMessage(conversationId, content) {
  return api.post(
    `/api/viewer/conversations/${conversationId}/messages`,
    { content },
    { timeout: ANSWER_TIMEOUT },
  );
}

// 답변 근거의 원본 기록을 현재 접근 등급으로 다시 확인해 받는다. 등급 밖 출처는 hidden=true로 온다.
export function getAnswerEvidence(conversationId, messageId) {
  return api.get(`/api/viewer/conversations/${conversationId}/messages/${messageId}/evidence`);
}

// 백엔드 오류를 화면에 보여줄 문장으로 바꾼다.
export function viewerErrorMessage(error) {
  const status = error.response?.status;
  const message = error.response?.data?.message;
  if (status === 401) return "로그인이 만료되었어요. 다시 로그인해 주세요.";
  if (status === 403) return "이 AI 클론에 접근할 권한이 없어요.";
  if (status === 404) return "대화를 찾을 수 없어요.";
  if (status === 409) return "대화가 변경되었어요. 다시 질문해 주세요.";
  if (status === 503) return "AI 대변인 서비스를 지금 사용할 수 없어요.";
  if (error.code === "ECONNABORTED") return "답변이 늦어지고 있어요. 잠시 후 다시 시도해 주세요.";
  if (!error.response) return "서버에 연결하지 못했어요.";
  return message || "답변을 받지 못했어요. 잠시 후 다시 시도해 주세요.";
}
