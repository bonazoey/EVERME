// 두 버전의 회차 결과를 합쳐 비교한다(bench 폴더에서 실행).
// 사용: node pool.mjs <버전A:회차,...> <버전B:회차,...>
//   예) node pool.mjs fixonly:1,2,3 merged:1,2,3  → results/result-fixonly-1.json … 를 읽는다.
//   앞 버전을 기준(전), 뒤 버전을 비교 대상(후)으로 본다. 튄 회차는 목록에서 빼고 한 번 더 돌려 결론이 같은지 본다.
import { readFileSync } from "node:fs";
import { median, percentile } from "./stats.mjs";

const [specA, specB] = process.argv.slice(2);
if (!specA || !specB) {
  console.log("사용: node pool.mjs <버전A:1,2,3> <버전B:1,2,3>");
  process.exit(1);
}
const specs = [specA, specB].map((x) => { const [v, n] = x.split(":"); return { v, rounds: n.split(",") }; });
const load = (v, rounds) => rounds.flatMap((n) => JSON.parse(readFileSync(`results/result-${v}-${n}.json`, "utf8")).results);
const fmt = (v) => {
  const a = v.filter((x) => x != null);
  return { n: a.length, avg: Math.round(a.reduce((s, x) => s + x, 0) / a.length), med: Math.round(median(a)), p90: percentile(a, 90) };
};
const rows = {};
for (const { v, rounds } of specs) {
  const all = load(v, rounds);
  const ok = all.filter((x) => x.status === 200 && x.ms != null);
  const judged = ok.filter((x) => typeof x.data?.reliability?.score === "number");
  rows[v] = {
    ok: `${ok.length}/${all.length}`,
    draft: fmt(ok.map((x) => x.draftMs)),
    done: fmt(ok.map((x) => x.ms)),
    rel: fmt(ok.map((x) => x.reliabilityMs)),
    // 판정이 실제로 돈 답변만 (못 찾음 등 판정을 건너뛴 답변 제외)
    doneJudged: fmt(judged.map((x) => x.ms)),
    insufficient: ok.filter((x) => x.data?.stage === "INSUFFICIENT").length,
    claims: Math.round((ok.reduce((s, x) => s + (x.data?.claims?.length ?? 0), 0) / ok.length) * 10) / 10,
    score: Math.round(judged.reduce((s, x) => s + x.data.reliability.score, 0) / judged.length),
    judgedN: judged.length,
  };
}
const [a, b] = specs.map((s) => s.v);
for (const [k, label] of [["draft", "첫 초안"], ["done", "답 확정"], ["doneJudged", "답 확정(판정 도는 답만)"], ["rel", "판정 완료"]]) {
  const x = rows[a][k], y = rows[b][k];
  const pct = (((x.med - y.med) / x.med) * 100).toFixed(1);
  console.log(`${label}\t${a} 평균 ${x.avg} 중앙 ${x.med} p90 ${x.p90} (n=${x.n})\t${b} 평균 ${y.avg} 중앙 ${y.med} p90 ${y.p90} (n=${y.n})\t중앙값 ${pct}% 단축`);
}
for (const v of [a, b]) {
  const r = rows[v];
  console.log(`${v}: 성공 ${r.ok} · 못 찾음 ${r.insufficient} · claim 평균 ${r.claims} · 판정된 답 ${r.judgedN}개 점수 평균 ${r.score}`);
}
