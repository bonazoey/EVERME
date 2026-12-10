// AI 대변인 답변 시간 측정
// 사용: EV_EMAIL, EV_PW 환경변수로 정보이용자 계정을 넘긴다(비밀번호를 파일에 적지 않는다).
//   node bench.mjs <label> <ownerEmail> [baseUrl]
//   BENCH_LIMIT=1 이면 앞 질문 1개만 보내 빠르게 점검한다.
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
].slice(0, Number(process.env.BENCH_LIMIT) || undefined);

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
console.log(`대화 ${conversationId} · 질문 ${questions.length}개`);

const results = [];
for (const [i, content] of questions.entries()) {
  // 앞 답이 끝난 뒤 다음 질문을 보낸다. 동시에 보내면 서로의 시간이 섞인다.
  const t0 = performance.now();
  const r = await call("POST", `/api/viewer/${conversationId}/messages`, { content }, token);
  const ms = Math.round(performance.now() - t0);
  const data = r.json?.data ?? r.json;
  results.push({ i: i + 1, content, status: r.status, ms, data });
  console.log(`${i + 1}\t${r.status}\t${ms}ms\t${String(data?.answer ?? "").replace(/\s+/g, " ").slice(0, 60)}`);
}

const times = results.filter((r) => r.status === 200).map((r) => r.ms);
const avg = Math.round(times.reduce((a, b) => a + b, 0) / Math.max(times.length, 1));
console.log(`성공 ${times.length}/${results.length} · 평균 ${avg}ms · 중앙값 ${Math.round(median(times))}ms · p90 ${percentile(times, 90)}ms · 최소 ${Math.min(...times)}ms · 최대 ${Math.max(...times)}ms`);

const dir = new URL("./results/", import.meta.url);
mkdirSync(dir, { recursive: true });
writeFileSync(new URL(`result-${label}.json`, dir), JSON.stringify({ label, base, ownerEmail, conversationId, measuredAt: new Date().toISOString(), results }, null, 2));
console.log(`저장: results/result-${label}.json`);
