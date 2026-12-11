// 회차 서버 로그에서 모델 호출 수·토큰을 모델별로 합산한다(비용 추정용).
// 사용: node usage.mjs <로그>...   예) node usage.mjs fixonly-1.log merged-1.log
//   비용은 모델 단가(입력·캐시 입력·출력 / 100만 토큰)를 곱해 직접 계산한다.
import { readFileSync } from "node:fs";

const files = process.argv.slice(2);
if (!files.length) {
  console.log("사용: node usage.mjs <로그>...");
  process.exit(1);
}
for (const file of files) {
  const by = {};
  const entry = (k) => (by[k] ??= { calls: 0, in: 0, out: 0, cached: 0 });
  for (const line of readFileSync(file, "utf8").split(/\r?\n/)) {
    const m = line.match(/llm event=usage stage=(\S+) model=(\S+) .*?actualInputTokens=(\d+) outputTokens=(\d+)(?: cachedInputTokens=(\d+))?/);
    if (m) {
      const e = entry(`${m[2]}(${m[1]})`);
      e.calls++; e.in += +m[3]; e.out += +m[4]; e.cached += +(m[5] ?? 0);
      continue;
    }
    // 구조화 출력(신뢰도 판정·검색어 생성)은 응답 로그에만 토큰이 남는다.
    const r = line.match(/LLM RESPONSE .*"model":"([^"]+)".*"promptTokens":(\d+),"completionTokens":(\d+)/);
    if (r) {
      const e = entry(`${r[1]}(structured)`);
      e.calls++; e.in += +r[2]; e.out += +r[3];
      const c = line.match(/"cached_tokens":(\d+)/);
      if (c) e.cached += +c[1];
    }
    const emb = line.match(/llm event=end stage=embedding model=(\S+) .*outcome=success/);
    if (emb) entry(`${emb[1]}(embedding)`).calls++;
  }
  let calls = 0, inp = 0, out = 0, cached = 0;
  console.log(`== ${file.split(/[\\/]/).pop()}`);
  for (const [k, e] of Object.entries(by)) {
    console.log(`${k}\t호출 ${e.calls}\t입력 ${e.in}\t(캐시 ${e.cached})\t출력 ${e.out}`);
    calls += e.calls; inp += e.in; out += e.out; cached += e.cached;
  }
  console.log(`합계\t호출 ${calls}\t입력 ${inp}\t(캐시 ${cached})\t출력 ${out}`);
}
