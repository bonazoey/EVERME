import test from "node:test";
import assert from "node:assert/strict";
import { playSegmentedAudio } from "../src/components/chat/segmentedAudioPlayback.mjs";

const tick = () => new Promise((resolve) => setImmediate(resolve));
// playStream은 받은 구간(pcm)을 기록하고 finish()나 중단 때까지 재생 중으로 둔다.
function fixture(load, onPlaying) {
  const played = [];
  const controller = new AbortController();
  let finishCurrent;
  const playStream = async (value, signal, onStart) => {
    played.push(value.pcm);
    onStart(() => 0);
    await new Promise((resolve) => { finishCurrent = resolve; signal.addEventListener("abort", resolve, { once: true }); });
  };
  const done = playSegmentedAudio({ load, signal: controller.signal, playStream, onPlaying });
  return { done, controller, played, finish: () => finishCurrent() };
}

test("starts the first segment while prefetching the next and plays in order", async () => {
  const requested = [];
  let finishNext;
  const f = fixture(async (index) => {
    requested.push(index);
    if (index === 1) await new Promise((resolve) => { finishNext = resolve; });
    return { pcm: index, segmentCount: 2 };
  });
  await tick();
  assert.deepEqual(requested, [0, 1]);
  assert.deepEqual(f.played, [0]);
  f.finish();
  await tick();
  assert.deepEqual(f.played, [0]);
  finishNext();
  await tick();
  assert.deepEqual(f.played, [0, 1]);
  f.finish();
  await f.done;
});

test("interrupting playback aborts prefetch and never plays a late segment", async () => {
  let nextSignal, finishNext;
  const f = fixture(async (index, signal) => {
    if (index === 1) {
      nextSignal = signal;
      await new Promise((resolve) => { finishNext = resolve; });
    }
    return { pcm: index, segmentCount: 2 };
  });
  await tick();
  f.controller.abort();
  await f.done;
  assert.equal(nextSignal.aborted, true);
  finishNext();
  await tick();
  assert.deepEqual(f.played, [0]);
});

test("a rejected segment is never played", async () => {
  const f = fixture(async (index) => {
    if (index === 1) throw new Error("speech failed");
    return { pcm: 0, segmentCount: 2 };
  });
  const rejected = assert.rejects(f.done, /speech failed/);
  await tick();
  f.finish();
  await rejected;
  assert.deepEqual(f.played, [0]);
});

test("reports each segment index and its text end when that segment starts playing", async () => {
  const playing = [];
  const f = fixture(async (index) => ({ pcm: index, segmentCount: 2, segmentEnd: index === 0 ? 12 : 30 }),
    (index, value) => playing.push([index, value.segmentEnd]));
  await tick();
  assert.deepEqual(playing, [[0, 12]]);
  f.finish();
  await tick();
  assert.deepEqual(playing, [[0, 12], [1, 30]]);
  f.finish();
  await f.done;
});

test("waits for a pending segment count before loading the next segment", async () => {
  const requested = [];
  let count;
  const f = fixture(async (index) => {
    requested.push(index);
    return { pcm: index, segmentCount: index === 0 ? new Promise((resolve) => { count = resolve; }) : 2 };
  });
  await tick();
  assert.deepEqual(f.played, [0]);
  assert.deepEqual(requested, [0]);
  count(2);
  await tick();
  assert.deepEqual(requested, [0, 1]);
  f.finish();
  await tick();
  assert.deepEqual(f.played, [0, 1]);
  f.finish();
  await f.done;
});
