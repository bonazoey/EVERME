import test from "node:test";
import assert from "node:assert/strict";
import { readOwnerReplyEvents } from "../src/app/apis/ownerReplyStream.mjs";

const event = (type, data) => `event:${type}\ndata:${JSON.stringify(data)}\n\n`;
function body(text) {
  const bytes = new TextEncoder().encode(text);
  return new ReadableStream({ start(controller) {
    // Deliberately split UTF-8 characters, frame boundaries and the audio payload across reads.
    for (let start = 0; start < bytes.length; start += 7) controller.enqueue(bytes.slice(start, start + 7));
    controller.close();
  } });
}

test("returns prepared audio with the saved answer and preserves text streaming", async () => {
  const deltas = [];
  const audio = { wav: "AQID".repeat(500), segmentCount: 3 };
  const saved = { id: 42, turns: [{ id: 7, assistant_text: "첫 문장. 나머지 답변." }] };
  const result = await readOwnerReplyEvents(body(event("delta", { text: "첫 문장. " })
    + event("delta", { text: "나머지 답변." }) + event("audio", audio) + event("done", saved)),
    new AbortController().signal, (text) => deltas.push(text));
  assert.deepEqual(deltas, ["첫 문장. ", "나머지 답변."]);
  assert.deepEqual(result, { ...saved, initialAudio: audio });
});

test("never releases prepared audio without a successfully saved answer", async () => {
  await assert.rejects(readOwnerReplyEvents(body(event("audio", { wav: "AQID", segmentCount: 1 })
    + event("error", { message: "저장 실패" })), new AbortController().signal, () => {}), /저장 실패/);
  await assert.rejects(readOwnerReplyEvents(body(event("audio", { wav: "AQID", segmentCount: 1 })),
    new AbortController().signal, () => {}), /완료되지 않았습니다/);
});

test("audio preparation failure preserves the successful text answer", async () => {
  const result = await readOwnerReplyEvents(body(event("audio_error", { message: "음성 실패" })
    + event("done", { id: 42 })), new AbortController().signal, () => {});
  assert.deepEqual(result, { id: 42, initialAudio: { error: "음성 실패" } });
});

test("text-only streams retain their existing response shape", async () => {
  const result = await readOwnerReplyEvents(body(event("done", { id: 42 })),
    new AbortController().signal, () => {});
  assert.deepEqual(result, { id: 42 });
});

test("cancellation discards buffered audio and answer data", async () => {
  const controller = new AbortController();
  const result = await readOwnerReplyEvents(body(event("delta", { text: "첫 문장" })
    + event("audio", { wav: "AQID", segmentCount: 1 }) + event("done", { id: 42 })),
    controller.signal, () => controller.abort());
  assert.equal(result, null);
});
