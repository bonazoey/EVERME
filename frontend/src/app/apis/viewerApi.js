import api, { authenticatedFetch } from "./axios";
import { createPcmStream, readSpeechResponse } from "../../components/chat/pcmStreamPlayback.mjs";

// 소유자 이메일로 새 대변인 대화를 시작한다.
export function createViewerConversation(ownerEmail) {
  return api.post("/api/viewer", { ownerEmail });
}

export function renameViewerConversation(jwt, conversationId, title) {
    return api.patch(`/api/viewer/${encodeURIComponent(conversationId)}`, { title }, {
        headers: { Authorization: `Bearer ${jwt}` },
    });
}

export function deleteViewerConversation(jwt, conversationId) {
    return api.delete(`/api/viewer/${encodeURIComponent(conversationId)}`, {
        headers: { Authorization: `Bearer ${jwt}` },
    });
}

// 로그인 이용자의 대변인 대화 목록을 마지막 질문 순으로 조회한다. 권한이 철회된 클론과의 대화는 포함하지 않는다.
// 새로고침 직후 공통 인증 헤더가 설정되기 전에도 불릴 수 있어 토큰을 직접 붙인다(소유자 대화 목록과 같은 방식).
export function getViewerConversations(jwt, signal) {
  return api.get("/api/viewer", {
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
  return api.get(`/api/viewer/${conversationId}`);
}

// 이 대화에서 서버가 아직 만들고 있는 내 답변을 조회한다. 다른 대화를 보다 돌아왔을 때 "답변 생성 중"을 다시 보여 준다.
// 응답 data: { pending: false } 또는 { pending: true, requestId, question, stage, steps(단계 목록), elapsedMs, draft(검증 전 초안), startedAt }
export function getViewerPending(conversationId, signal) {
  return api.get(`/api/viewer/${conversationId}/pending`, { signal });
}

// 선택한 클론과의 가장 최근 대변인 대화 이력을 조회한다.
export function getCurrentViewerConversation(ownerEmail) {
  return api.get("/api/viewer/current", { params: { ownerEmail } });
}

// 서버가 보낸 SSE(text/event-stream) 응답을 이벤트 단위로 읽는다. onEvent(type, payload)가 true를 돌려주면 읽기를 멈춘다.
async function readServerEvents(response, signal, onEvent) {
  const reader = response.body.getReader();
  const cancelReader = () => { void reader.cancel().catch(() => {}); };
  signal?.addEventListener("abort", cancelReader, { once: true });
  // read()와 별개로 거절되는 closed Promise도 중지 시 처리한다.
  void reader.closed.catch(() => {});
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      buffer = (buffer + decoder.decode(value, { stream: !done })).replace(/\r\n/g, "\n");
      let boundary;
      while ((boundary = buffer.indexOf("\n\n")) !== -1) {
        const frame = buffer.slice(0, boundary);
        buffer = buffer.slice(boundary + 2);
        const lines = frame.split("\n");
        const type = lines.find((line) => line.startsWith("event:"))?.slice(6).trim();
        const data = lines.filter((line) => line.startsWith("data:")).map((line) => line.slice(5).trimStart()).join("\n");
        if (!data) continue;
        if (onEvent(type, JSON.parse(data))) {
          cancelReader();
          return;
        }
      }
      if (done) return;
    }
  } finally {
    signal?.removeEventListener("abort", cancelReader);
    reader.releaseLock();
  }
}

// 화면의 오류 처리(viewerErrorMessage)가 axios 오류와 같은 형태로 읽도록 상태 코드와 본문을 붙인다.
function serverError(status, body) {
  return Object.assign(new Error(body?.message ?? "답변을 받지 못했어요."), { response: { status, data: body ?? {} } });
}

// 대변인 질문을 스트림으로 보낸다. 진행 상태({ stage, steps, elapsedMs }: 현재 단계와 지금까지의 단계 목록)를 onStatus로,
// 검증 전 답변 초안(지금까지의 문장 전체)을 onDraft로 알리고, 검증·저장을 마친 답변(done)을 돌려준다.
// 초안은 바뀌거나 버려질 수 있어 화면은 "확인 전"으로만 보여 주고 done 답변으로 바꿔 끼운다.
// signal로 중지하면 null을 돌려준다. 서버의 답변 생성 중지는 stopViewerMessage로 따로 알린다(저장 전이면 저장하지 않음).
// 신뢰성 판정이 남은 답변(reliability.status가 PENDING)은 done에서 바로 돌려주고, 같은 연결로 이어 오는
// reliability 이벤트({ messageId, reliability })를 onReliability로 알린다. 그 사이 중지하면 판정은 대화 이력에서 다시 읽는다.
// voice=true(음성 대화)면 서버가 답변 확정 즉시 만든 첫 구간 음성 조각을 저장을 기다리지 않고 보낸다.
// 첫 조각이 오면 onAudio({ stream })으로 조각 스트림을 넘기고, 전체 구간 수는 돌려주는 답변의 initialAudio에 담는다.
// 저장이 실패하거나(error) 연결이 끝나면 조각 스트림도 실패로 끝내 재생을 멈추게 한다.
export async function streamViewerMessage(jwt, conversationId, content, requestId, signal, onStatus, onDraft, onReliability,
  { voice = false, onAudio } = {}) {
  if (signal?.aborted) return null;
  let response;
  try {
    response = await authenticatedFetch(
      `${api.defaults.baseURL}/api/viewer/${encodeURIComponent(conversationId)}/messages/stream?requestId=${encodeURIComponent(requestId)}&voice=${voice}`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${jwt}`,
          "Content-Type": "application/json",
          // 스트림을 열기 전 오류(권한·대화 없음)는 JSON으로 받는다.
          Accept: "text/event-stream, application/json",
        },
        body: JSON.stringify({ content }),
        signal,
      },
    );
  } catch (failure) {
    if (signal?.aborted || failure?.name === "AbortError") return null;
    throw failure;
  }
  if (!response.ok) {
    throw serverError(response.status, await response.json().catch(() => ({})));
  }
  if (!response.body) throw serverError(502, { message: "스트리밍 응답을 읽을 수 없어요." });
  let result = null;
  let failure = null;
  let answered;
  let audioStream = null;
  let audioFinished = false;
  let initialAudio;
  let reliabilitySettled = false;
  // 답변을 받은 뒤에도 판정(reliability)과 첫 구간 음성을 다 받을 때까지 연결을 읽는다.
  const finished = () => Boolean(result) && reliabilitySettled && (!audioStream || audioFinished);
  const answeredEvent = new Promise((resolve) => {
    answered = resolve;
  });
  const reading = readServerEvents(response, signal, (type, payload) => {
    if (type === "status") onStatus?.(payload);
    if (type === "draft") onDraft?.(payload.text);
    if (type === "audio_chunk") {
      if (!audioStream) {
        audioStream = createPcmStream();
        initialAudio = { ...initialAudio, streamed: true };
        onAudio?.({ stream: audioStream, segmentEnd: payload.segmentEnd, text: payload.text });
      }
      audioStream.push(Uint8Array.from(atob(payload.pcm), (character) => character.charCodeAt(0)));
    }
    if (type === "audio_end") {
      audioStream?.end();
      audioFinished = true;
      return finished();
    }
    if (type === "audio_segments") initialAudio = { ...initialAudio, segmentCount: payload.segmentCount, speech: payload.speech };
    if (type === "audio_error") {
      audioStream?.fail(new Error(payload.message));
      audioFinished = true;
      initialAudio = { error: payload.message };
      return finished();
    }
    if (type === "done") {
      result = initialAudio ? { ...payload, initialAudio } : payload;
      // 판정이 남았으면 연결을 계속 읽어 reliability 이벤트를 기다린다.
      reliabilitySettled = payload?.reliability?.status !== "PENDING";
      answered();
      return finished();
    }
    if (type === "reliability") {
      onReliability?.(payload);
      reliabilitySettled = true;
      return finished();
    }
    if (type === "error") {
      failure = serverError(payload.status ?? 502, payload);
      audioStream?.fail(new Error(payload.message ?? "답변을 저장하지 못했어요."));
      return true;
    }
    return false;
  });
  // 첫 구간 음성을 끝까지 받지 못하고 연결이 끝났으면(오류·중지·끊김) 재생도 멈추게 한다.
  void reading.finally(() => audioStream?.fail(new Error("답변 음성을 끝까지 받지 못했어요."))).catch(() => {});
  try {
    await Promise.race([reading, answeredEvent]);
    // 답변을 받은 뒤의 판정 대기 중 오류(연결 끊김·중지)는 답변에 영향을 주지 않는다.
    if (result) reading.catch(() => {});
  } catch (error) {
    if (signal?.aborted || error?.name === "AbortError") return null;
    throw error;
  }
  if (signal?.aborted) return null;
  if (failure) throw failure;
  if (!result) throw serverError(502, { message: "답변이 완료되지 않았어요. 다시 시도해 주세요." });
  return result;
}

// 진행 중인 스트림 질문을 중지한다. 서버가 저장을 시작한 뒤라면 답변은 그대로 저장된다.
export function stopViewerMessage(jwt, requestId) {
  return api.post(`/api/viewer/stream/${encodeURIComponent(requestId)}/stop`, null, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

// 대변인 대화의 실시간 음성 입력을 연결한다(듣기·전사만, 모델이 스스로 답하지 않음). 클론 이용 권한이 있어야 한다.
export function connectViewerVoiceInput(jwt, ownerEmail, sdp) {
  return api.post("/api/viewer/voice-input", sdp, {
    headers: { Authorization: `Bearer ${jwt}`, "Content-Type": "application/sdp" },
    params: { ownerEmail },
    timeout: 55000,
  });
}

// 실시간 음성 입력 연결을 종료한다.
export function disconnectViewerVoiceInput(jwt, id) {
  return api.delete(`/api/viewer/voice-input/${encodeURIComponent(id)}`, {
    headers: { Authorization: `Bearer ${jwt}` },
  });
}

// 저장된 대변인 답변의 음성을 TTS가 만드는 대로 받는다. segmentEnd는 이 구간이 끝나는 읽을 글(speech) 위치다. 소유자가 고른 목소리로, 추론 문장은 "제 추측으로는"을 붙여 읽는다.
// segment를 주면 긴 답변을 나눈 구간 하나만 받는다(소유자 대화 음성과 같은 규칙). { pcm, segmentCount }를 돌려준다.
export async function getViewerMessageAudio(jwt, conversationId, messageId, signal, segment) {
  const query = segment == null ? "" : `?segment=${encodeURIComponent(segment)}`;
  return readSpeechResponse(await authenticatedFetch(
    `${api.defaults.baseURL}/api/viewer/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/audio${query}`,
    { headers: { Authorization: `Bearer ${jwt}`, Accept: "audio/pcm, application/json" }, signal }));
}

// 답변 근거의 원본 기록을 현재 접근 등급으로 다시 확인해 받는다. 등급 밖 출처는 hidden=true로 온다.
export function getAnswerEvidence(conversationId, messageId) {
  return api.get(`/api/viewer/${conversationId}/messages/${messageId}/evidence`);
}

// 백엔드 오류를 화면에 보여줄 문장으로 바꾼다.
export function viewerErrorMessage(error) {
  const status = error.response?.status;
  const message = error.response?.data?.message;
  if (status === 401) return "로그인이 만료되었어요. 다시 로그인해 주세요.";
  if (status === 403) return "이 AI 클론에 접근할 권한이 없어요.";
  if (status === 404) return "대화를 찾을 수 없어요.";
  // 409는 '대화 변경'과 '접근 범위가 바뀌어 이어갈 수 없음'이 있어 서버 안내를 우선한다.
  if (status === 409) return message || "대화가 변경되었어요. 다시 질문해 주세요.";
  if (status === 503) return "AI 대변인 서비스를 지금 사용할 수 없어요.";
  if (error.code === "ECONNABORTED") return "답변이 늦어지고 있어요. 잠시 후 다시 시도해 주세요.";
  if (!error.response) return "서버에 연결하지 못했어요.";
  return message || "답변을 받지 못했어요. 잠시 후 다시 시도해 주세요.";
}
