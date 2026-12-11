// AI 대변인 답변 시간 측정
// 사용: EV_EMAIL, EV_PW 환경변수로 정보이용자 계정을 넘긴다(비밀번호를 파일에 적지 않는다).
//   node bench.mjs <label> <ownerEmail> [baseUrl]
//   BENCH_LIMIT=1 이면 앞 질문 1개만 보내 빠르게 점검한다. BENCH_FROM=3 이면 4번째 질문부터 보낸다.
//   화면과 같은 스트림 API로 보내 세 시점을 잰다: 첫 초안(draft) · 답 확정(done) · 신뢰도 판정 완료(reliability).
//   판정을 답 뒤로 뺀 버전은 done 뒤에 reliability 이벤트가 오고, 그 전 버전은 done에 판정이 들어 있어 두 시점이 같다.
//   다음 질문은 판정까지 끝난 뒤 보낸다(뒤에서 도는 판정이 다음 질문 시간에 섞이지 않게).
// 결과: results/result-<label>.json (개인 대화 내용이 들어 있어 커밋하지 않는다)
import { mkdirSync, writeFileSync } from "node:fs";
import { median, percentile } from "./stats.mjs";

const [label, ownerEmail, base = "http://localhost:8081"] = process.argv.slice(2);
if (!label || !ownerEmail) {
  console.log("사용: node bench.mjs <label> <ownerEmail> [baseUrl]");
  process.exit(1);
}
if (!process.env.EV_EMAIL || !process.env.EV_PW) {
  console.log("EV_EMAIL, EV_PW 환경변수가 필요합니다.");
  process.exit(1);
}

const questions = [
  "좋아하는 음식이 뭐야?",
  "주말에는 보통 뭐 해?",
  "요즘 무슨 고민 있어?",
  "어떤 성격이라고 생각해?",
  "취미가 뭐야?",
  "가장 기억에 남는 여행은?",
  "스트레스 받으면 어떻게 풀어?",
  "일할 때 중요하게 생각하는 게 뭐야?",
  "가족이랑은 어떻게 지내?",
  "앞으로 하고 싶은 일이 뭐야?",
];
// BENCH_QUESTIONS="질문1|질문2"로 질문 목록을 바꿀 수 있다(후속 질문처럼 문맥이 필요한 흐름 점검용).
const selected = (process.env.BENCH_QUESTIONS ? process.env.BENCH_QUESTIONS.split("|") : questions)
  .slice(Number(process.env.BENCH_FROM) || 0).slice(0, Number(process.env.BENCH_LIMIT) || undefined);

async function call(method, path, body, token) {
  const res = await fetch(base + path, {
    method,
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json;
  try { json = JSON.parse(text); } catch { json = { raw: text.slice(0, 300) }; }
  return { status: res.status, json };
}

const login = await call("POST", "/api/member/login", { email: process.env.EV_EMAIL, password: process.env.EV_PW });
const token = login.json?.token ?? login.json?.data?.token;
if (!token) { console.log("로그인 실패", login.status); process.exit(1); }

// 회차마다 새 대화로 시작해야 대화 길이가 같아진다.
const created = await call("POST", "/api/viewer", { ownerEmail }, token);
const conversationId = created.json?.sessionId ?? created.json?.data?.sessionId;
if (!conversationId) { console.log("대화 생성 실패", created.status); process.exit(1); }
console.log(`대화 ${conversationId} · 질문 ${selected.length}개`);

// 스트림 질문 하나를 보내고 이벤트 시각을 잰다. 반환: status, draftMs(첫 초안), ms(답 확정), reliabilityMs(판정 완료), data(답변)
async function ask(content) {
  const t0 = performance.now();
  const at = () => Math.round(performance.now() - t0);
  const res = await fetch(`${base}/api/viewer/${conversationId}/messages/stream?requestId=${crypto.randomUUID()}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Accept: "text/event-stream, application/json", Authorization: `Bearer ${token}` },
    body: JSON.stringify({ content }),
  });
  if (!res.ok || !res.body) return { status: res.status, ms: at() };
  // statuses: 진행 알림이 온 시각과 그때의 단계 이름(단계 목록 화면 확인용)
  const out = { status: 200, draftMs: null, ms: null, reliabilityMs: null, data: null, statuses: [] };
  const decoder = new TextDecoder();
  let buffer = "";
  for await (const chunk of res.body) {
    buffer = (buffer + decoder.decode(chunk, { stream: true })).replace(/\r\n/g, "\n");
    let boundary;
    while ((boundary = buffer.indexOf("\n\n")) !== -1) {
      const frame = buffer.slice(0, boundary);
      buffer = buffer.slice(boundary + 2);
      const type = frame.match(/^event:(.*)$/m)?.[1].trim();
      const data = frame.split("\n").filter((l) => l.startsWith("data:")).map((l) => l.slice(5).trimStart()).join("\n");
      if (type === "status") out.statuses.push({ at: at(), ...JSON.parse(data) });
      if (type === "draft" && out.draftMs == null) out.draftMs = at();
      if (type === "done") {
        out.ms = at();
        out.data = JSON.parse(data);
        if (out.data?.reliability?.status !== "PENDING") out.reliabilityMs = out.ms;
      }
      if (type === "reliability") {
        out.reliabilityMs = at();
        out.data = { ...out.data, reliability: JSON.parse(data).reliability };
      }
      if (type === "error") {
        const failure = JSON.parse(data);
        out.status = failure.status ?? 502;
        out.error = failure.message;
        out.ms = at();
      }
    }
  }
  return out;
}

const results = [];
for (const [i, content] of selected.entries()) {
  // 앞 답(판정 포함)이 끝난 뒤 다음 질문을 보낸다. 동시에 보내면 서로의 시간이 섞인다.
  const r = await ask(content);
  results.push({ i: i + 1, content, ...r });
  console.log(`${i + 1}\t${r.status}${r.error ? ` (${r.error})` : ""}\t초안 ${r.draftMs}ms\t확정 ${r.ms}ms\t판정 ${r.reliabilityMs}ms\t${String(r.data?.answer ?? "").replace(/\s+/g, " ").slice(0, 50)}`);
}

const ok = results.filter((r) => r.status === 200 && r.ms != null);
const summary = (label, values) => {
  const v = values.filter((x) => x != null);
  const avg = Math.round(v.reduce((a, b) => a + b, 0) / Math.max(v.length, 1));
  console.log(`${label}: 평균 ${avg}ms · 중앙값 ${Math.round(median(v))}ms · p90 ${percentile(v, 90)}ms · 최소 ${Math.min(...v)}ms · 최대 ${Math.max(...v)}ms`);
};
console.log(`성공 ${ok.length}/${results.length}`);
summary("첫 초안", ok.map((r) => r.draftMs));
summary("답 확정", ok.map((r) => r.ms));
summary("판정 완료", ok.map((r) => r.reliabilityMs));

const dir = new URL("./results/", import.meta.url);
mkdirSync(dir, { recursive: true });
writeFileSync(new URL(`result-${label}.json`, dir), JSON.stringify({ label, base, ownerEmail, conversationId, measuredAt: new Date().toISOString(), results }, null, 2));
console.log(`저장: results/result-${label}.json`);
