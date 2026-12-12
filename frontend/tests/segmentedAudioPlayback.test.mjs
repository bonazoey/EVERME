import test from "node:test";
import assert from "node:assert/strict";
import { playSegmentedAudio } from "../src/components/chat/segmentedAudioPlayback.mjs";

const tick = () => new Promise((resolve) => setImmediate(resolve));
function fixture(load) {
  const played = [], revoked = [];
  const controller = new AbortController();
  const audio = { pause() {}, removeAttribute() {}, async play() { played.push(this.src); } };
  const done = playSegmentedAudio({ audio, load, signal: controller.signal,
    createUrl: (blob) => `blob:${blob}`, revokeUrl: (url) => revoked.push(url) });
  return { audio, done, controller, played, revoked };
}

test("starts the first segment while prefetching the next and plays in order", async () => {
  const requested = [];
  let finishNext;
  const f = fixture(async (index) => {
    requested.push(index);
    if (index === 1) await new Promise((resolve) => { finishNext = resolve; });
    return { blob: index, segmentCount: 2 };
  });
  await tick();
  assert.deepEqual(requested, [0, 1]);
  assert.deepEqual(f.played, ["blob:0"]);
  f.audio.onended();
  await tick();
  assert.deepEqual(f.played, ["blob:0"]);
  finishNext();
  await tick();
  assert.deepEqual(f.played, ["blob:0", "blob:1"]);
  f.audio.onended();
  await f.done;
  assert.deepEqual(f.revoked, ["blob:0", "blob:1"]);
});

test("interrupting playback aborts prefetch and never plays a late segment", async () => {
  let nextSignal, finishNext;
  const f = fixture(async (index, signal) => {
    if (index === 1) {
      nextSignal = signal;
      await new Promise((resolve) => { finishNext = resolve; });
    }
    return { blob: index, segmentCount: 2 };
  });
  await tick();
  f.controller.abort();
  await f.done;
  assert.equal(nextSignal.aborted, true);
  finishNext();
  await tick();
  assert.deepEqual(f.played, ["blob:0"]);
  assert.deepEqual(f.revoked, ["blob:0"]);
});

test("a rejected segment is never played and cleans up the current player", async () => {
  const f = fixture(async (index) => {
    if (index === 1) throw new Error("transcript mismatch");
    return { blob: 0, segmentCount: 2 };
  });
  const rejected = assert.rejects(f.done, /transcript mismatch/);
  await tick();
  f.audio.onended();
  await rejected;
  assert.deepEqual(f.played, ["blob:0"]);
  assert.deepEqual(f.revoked, ["blob:0"]);
});

test("reports each segment index and its text end when that segment starts playing", async () => {
  const playing = [];
  const audio = { pause() {}, removeAttribute() {}, async play() {} };
  const done = playSegmentedAudio({ audio, signal: new AbortController().signal,
    load: async (index) => ({ blob: index, segmentCount: 2, segmentEnd: index === 0 ? 12 : 30 }),
    onPlaying: (index, value) => playing.push([index, value.segmentEnd]),
    createUrl: (blob) => `blob:${blob}`, revokeUrl: () => {} });
  await tick();
  assert.deepEqual(playing, [[0, 12]]);
  audio.onended();
  await tick();
  assert.deepEqual(playing, [[0, 12], [1, 30]]);
  audio.onended();
  await done;
});
