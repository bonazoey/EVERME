import api, { authenticatedFetch } from "./axios";

export function getMyDomainElementScores(jwt, domain, signal) {
  return api.get(`/api/analysis/domains/${encodeURIComponent(domain)}/elements`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function createAnalysisJob(jwt) {
  return api.post("/api/analysis/jobs", null, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 600000,
  });
}

// 서버가 처리한 세션 수와 최종 평가 상태를 받아 실제 진행률을 표시한다.
export async function streamMyAnalysis(jwt, signal, onProgress) {
  const { data } = await createAnalysisJob(jwt);
  return subscribeAnalysisJobEvents(jwt, data.jobId, signal, onProgress);
}

export function getLatestAnalysisJob(jwt, signal) {
  return api.get("/api/analysis/jobs/latest", { headers: { Authorization: `Bearer ${jwt}` }, signal });
}

export async function subscribeAnalysisJobEvents(jwt, jobId, signal, onProgress) {
  const response = await authenticatedFetch(`${api.defaults.baseURL}/api/analysis/jobs/${encodeURIComponent(jobId)}/events`, {
    method: "GET",
    cache: "no-store",
    headers: { Authorization: `Bearer ${jwt}`, Accept: "text/event-stream, application/json" },
    signal,
  });
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.message ?? "분석 요청에 실패했어요.");
  }
  if (!response.body) throw new Error("분석 진행 상황을 읽을 수 없어요.");
  const reader = response.body.getReader();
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
        const payload = JSON.parse(data);
        if (type === "progress") onProgress(payload);
        if (type === "error") throw new Error(payload.message);
        if (type === "done") return payload;
      }
      if (done) throw new Error("분석 연결이 끊겼어요. 다시 시도해 주세요.");
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

export function getMyCloneDashboard(jwt, signal) {
  return api.get("/api/clone", {
    headers: { Authorization: `Bearer ${jwt}` },
    signal,
  });
}
