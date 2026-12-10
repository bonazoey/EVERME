// 서버 로그를 질문(req 번호)별로 묶어 구간 시간을 집계한다.
// 사용: node agg.mjs <서버 로그> [results/result-<label>.json]
// 버전마다 서버를 새로 켜고 새 로그 파일로 측정해야 다른 회차가 섞이지 않는다.
import { readFileSync } from "node:fs";
import { median, percentile } from "./stats.mjs";

const [logPath, resultPath] = process.argv.slice(2);
if (!logPath) { console.log("사용: node agg.mjs <서버 로그> [결과 JSON]"); process.exit(1); }

const lines = readFileSync(logPath, "utf8").replace(/\x1b\[[0-9;]*m/g, "").split(/\r?\n/);
const reqs = new Map();
const get = (id) => {
  if (!reqs.has(id)) reqs.set(id, { rounds: 0, roundMs: 0, judge: 0, emb: 0, embN: 0, tools: [], toolMs: 0, summary: 0, inputTokens: 0, total: 0 });
  return reqs.get(id);
};
const num = (l, key) => Number(l.match(new RegExp(`${key}=(\\d+)`))?.[1] ?? 0);

for (const l of lines) {
  const id = l.match(/ req=(\d+)/)?.[1];
  if (!id) continue;
  const r = get(id);
  if (/llm event=end stage=answer .*mode=tools_stream/.test(l)) { r.rounds++; r.roundMs += num(l, "totalMs"); }
  else if (/llm event=end stage=answer .*mode=structured/.test(l)) r.judge += num(l, "totalMs");
  else if (/llm event=end stage=embedding/.test(l)) { r.emb += num(l, "totalMs"); r.embN++; }
  else if (/llm event=end stage=summary/.test(l)) r.summary += num(l, "totalMs");
  else if (/knowledge_tool/.test(l)) { r.tools.push(l.match(/tool=(\w+)/)?.[1]?.replace(/^(search|read|get)\w*/, (m, p) => p[0]) ?? "?"); r.toolMs += num(l, "elapsedMs"); }
  else if (/request event=usage/.test(l)) r.inputTokens = num(l, "actualInputTokens");
  else if (/timing event=end operation=viewer.answer/.test(l)) r.total = num(l, "totalMs");
}

const done = [...reqs.entries()].filter(([, r]) => r.total);
console.log("req\ttotal\trounds\troundMs\tjudge\temb(n)\ttoolMs\tsummary\tinTok\ttools(s=검색 r=원문 g=성향)");
for (const [id, r] of done) {
  console.log([id, r.total, r.rounds, r.roundMs, r.judge, `${r.emb}(${r.embN})`, r.toolMs, r.summary, r.inputTokens, r.tools.join(",")].join("\t"));
}

const avg = (key) => Math.round((done.reduce((a, [, r]) => a + r[key], 0) / Math.max(done.length, 1)) * 10) / 10;
const totals = done.map(([, r]) => r.total);
console.log(`\n질문 ${done.length}개`);
console.log(`완료 시간: 평균 ${avg("total")}ms · 중앙값 ${median(totals)}ms · p90 ${percentile(totals, 90)}ms`);
console.log(`평균: 모델 왕복 ${avg("rounds")}회 ${avg("roundMs")}ms · 판정 ${avg("judge")}ms · 임베딩 ${avg("emb")}ms · 도구 ${avg("toolMs")}ms · 제목 ${avg("summary")}ms · 입력 토큰 ${avg("inputTokens")}`);
console.log(`원문 읽기(readConversation)가 나온 질문: ${done.filter(([, r]) => r.tools.includes("r")).length}개`);

if (resultPath) {
  const results = JSON.parse(readFileSync(resultPath, "utf8")).results;
  const insufficient = results.filter((x) => x.data?.stage === "INSUFFICIENT").length;
  const claims = results.reduce((a, x) => a + (x.data?.claims?.length ?? 0), 0);
  console.log(`품질: 못 찾음(INSUFFICIENT) ${insufficient}/${results.length} · claim 평균 ${Math.round((claims / Math.max(results.length, 1)) * 10) / 10}개`);
}
