import test from "node:test";
import assert from "node:assert/strict";
import { readOwnerReplyEvents } from "../src/app/apis/ownerReplyStream.mjs";
import { analysisProgress } from "../src/app/(service)/owner/clone/analysisProgress.mjs";

test("analysis and assessment occupy opposite sectors with independent actual progress", () => {
  const state = analysisProgress({ status: "running", analysis: { total: 250, completed: 120 }, assessment: { total: 250, completed: 80 } });
  assert.equal(state.analysis.direction, "counterclockwise");
  assert.equal(state.assessment.direction, "clockwise");
  assert.equal(state.analysis.extent, 50);
  assert.equal(state.assessment.extent, 50);
  assert.equal(state.analysis.completed, 24);
  assert.equal(state.assessment.completed, 16);
  assert.equal(state.label, "분석 120/250 · 평가 80/250");
});

test("no assessment uses the full circle and failed or skipped work is not success", () => {
  const state = analysisProgress({ status: "failed", analysis: { total: 4, completed: 2, failed: 1, skipped: 1 }, assessment: { total: 0 } });
  assert.equal(state.analysis.extent, 100);
  assert.equal(state.assessment.extent, 0);
  assert.equal(state.analysis.completed, 50);
  assert.equal(state.analysis.other, 50);
  assert.match(state.label, /실패 1/);
  assert.match(state.label, /건너뜀 1/);
  assert.match(state.label, /중단됨/);
  assert.equal(analysisProgress(null).analysis.extent, 0);
});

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
  const streams = [];
  const statuses = [];
  const saved = { id: 42, turns: [{ id: 7, assistant_text: "첫 문장. 나머지 답변." }] };
  const progress = { stage: "records", steps: [{ stage: "planning", atMs: 0 }, { stage: "records", atMs: 900, count: 2 }], elapsedMs: 1000 };
  const result = await readOwnerReplyEvents(body(event("status", progress) + event("delta", { text: "첫 문장. " })
    + event("audio_chunk", { pcm: "AQID", segmentEnd: 5 }) + event("delta", { text: "나머지 답변." })
    + event("audio_chunk", { pcm: "BAU=", segmentEnd: 5 }) + event("audio_end", {})
    + event("audio_segments", { segmentCount: 3 }) + event("done", saved)),
    new AbortController().signal, (text) => deltas.push(text), undefined, (audio) => streams.push(audio),
    (status) => statuses.push(status));
  assert.deepEqual(statuses, [progress]);
  assert.deepEqual(deltas, ["첫 문장. ", "나머지 답변."]);
  assert.equal(streams.length, 1);
  assert.equal(streams[0].segmentEnd, 5);
  const chunks = [];
  for await (const chunk of streams[0].stream) chunks.push([...chunk]);
  assert.deepEqual(chunks, [[1, 2, 3], [4, 5]]);
  assert.deepEqual(result, { ...saved, initialAudio: { streamed: true, segmentEnd: 5, segmentCount: 3 } });
});

test("a failed save rejects the answer and stops the streamed first segment", async () => {
  const streams = [];
  await assert.rejects(readOwnerReplyEvents(body(event("audio_chunk", { pcm: "AQID", segmentEnd: 3 })
    + event("error", { message: "저장 실패" })), new AbortController().signal, () => {}, undefined,
    (audio) => streams.push(audio)), /저장 실패/);
  await assert.rejects(async () => { for await (const chunk of streams[0].stream) void chunk; }, /끝까지 받지 못했습니다/);
  await assert.rejects(readOwnerReplyEvents(body(event("audio_chunk", { pcm: "AQID", segmentEnd: 3 })),
    new AbortController().signal, () => {}), /완료되지 않았습니다/);
});

test("an audio failure during streaming stops the first segment but keeps the text answer", async () => {
  const streams = [];
  const result = await readOwnerReplyEvents(body(event("audio_chunk", { pcm: "AQID", segmentEnd: 3 })
    + event("audio_error", { message: "음성 실패" }) + event("done", { id: 42 })),
    new AbortController().signal, () => {}, undefined, (audio) => streams.push(audio));
  await assert.rejects(async () => { for await (const chunk of streams[0].stream) void chunk; }, /음성 실패/);
  assert.deepEqual(result, { id: 42, initialAudio: { error: "음성 실패" } });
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
    + event("audio_chunk", { pcm: "AQID", segmentEnd: 3 }) + event("done", { id: 42 })),
    controller.signal, () => controller.abort());
  assert.equal(result, null);
});

