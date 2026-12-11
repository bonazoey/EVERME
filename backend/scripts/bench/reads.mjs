// 원문 읽기(readConversation)가 왜 남았는지 응답 trace로 분류한다(bench 폴더에서 실행).
// 사용: node reads.mjs <버전:회차,...> [<버전:회차,...> ...]   예) node reads.mjs fixonly:1,2,3 merged:1,2,3
//   total: 읽기 호출 수 · withContext: 앞뒤 범위를 함께 읽은 호출
//   alreadyInlined: 검색 결과에 이미 실린 원문을 다시 읽음(truncatedInline: 그중 잘려서 실린 원문)
//   inDocNotInlined: 문맥 문서의 출처지만 싣지 않은 원문 · other: 그 밖
import { readFileSync } from "node:fs";

const specs = process.argv.slice(2);
if (!specs.length) {
  console.log("사용: node reads.mjs <버전:1,2,3> ...");
  process.exit(1);
}
for (const spec of specs) {
  const [v, n] = spec.split(":");
  const rows = n.split(",").flatMap((r) => JSON.parse(readFileSync(`results/result-${v}-${r}.json`, "utf8")).results);
  const tally = { total: 0, withContext: 0, alreadyInlined: 0, truncatedInline: 0, inDocNotInlined: 0, other: 0 };
  for (const row of rows) {
    const inlined = new Map();
    const docIds = new Set();
    for (const step of row.data?.trace ?? []) {
      if (step.tool === "readConversation") {
        tally.total++;
        const id = step.arguments?.messageId;
        if ((step.arguments?.beforePairs ?? 0) + (step.arguments?.afterPairs ?? 0) > 0) tally.withContext++;
        if (inlined.has(id)) { tally.alreadyInlined++; if (inlined.get(id)) tally.truncatedInline++; }
        else if (docIds.has(id)) tally.inDocNotInlined++;
        else tally.other++;
        continue;
      }
      for (const item of Array.isArray(step.result) ? step.result : []) {
        if (item.fromDocument) inlined.set(item.id, !!item.truncated);
        for (const m of item.messageIds ?? []) docIds.add(m);
      }
    }
  }
  console.log(v, JSON.stringify(tally));
}
