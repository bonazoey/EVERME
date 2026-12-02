import test from "node:test";
import assert from "node:assert/strict";
import { createOwnerVoiceSession } from "../src/app/(service)/owner/chat/ownerVoiceSession.mjs";

const tick = () => new Promise((resolve) => setImmediate(resolve));
function fixture(overrides = {}) {
  const sent = [], states = [], errors = [], turns = [], disconnected = [], audioRequests = [], played = [], revoked = [];
  const track = { enabled: true, stop() { this.stopped = true; } };
  const stream = { getTracks: () => [track], getAudioTracks: () => [track] };
  const channel = { readyState: "open", send: (data) => sent.push(JSON.parse(data)), close() { this.closed = true; } };
  let peer;
  class Peer {
    constructor() { peer = this; }
    addTrack() {}
    createDataChannel() { return channel; }
    async createOffer() { return { sdp: "v=0\nm=audio" }; }
    async setLocalDescription() {}
    async setRemoteDescription() { channel.onopen(); }
    close() { this.closed = true; }
  }
  const session = createOwnerVoiceSession({
    connect: async () => ({ id: "local-id", sdp: "v=0" }),
    disconnect: async (id) => { disconnected.push(id); },
    onTurn: async (text) => { turns.push(text); return { text: "저장된 답변", conversationId: 42, messageId: 7 }; },
    onAudio: async (answer) => { audioRequests.push(answer); return new Blob(["verified audio"]); },
    onAudioStop: async () => {},
    onInterrupt: () => {}, onState: (state) => states.push(state), onError: (error) => errors.push(error),
    mediaDevices: { getUserMedia: async () => stream }, PeerConnection: Peer,
    createAudio: () => ({ pause() {}, removeAttribute() {}, async play() { played.push(this.src); } }),
    createUrl: () => "blob:verified", revokeUrl: (url) => revoked.push(url),
    setTimer: () => 1, clearTimer: () => {}, ...overrides,
  });
  const event = (data) => channel.onmessage({ data: JSON.stringify(data) });
  return { session, event, sent, states, errors, turns, disconnected, audioRequests, played, revoked, track, channel, get peer() { return peer; } };
}

test("continuous speech automatically uses the existing dialogue and speaks only its answer", async () => {
  const f = fixture();
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "input_audio_buffer.speech_stopped", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕하세요" });
  await tick();
  assert.deepEqual(f.turns, ["안녕하세요"]);
  assert.deepEqual(f.audioRequests, [{ text: "저장된 답변", conversationId: 42, messageId: 7 }]);
  assert.deepEqual(f.played, ["blob:verified"]);
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "중복" });
  await tick();
  assert.equal(f.turns.length, 1);
  f.session.close();
  assert.equal(f.track.stopped, true);
  assert.equal(f.peer.closed, true);
  assert.deepEqual(f.disconnected, ["local-id"]);
});

test("a new utterance interrupts playback and discards a late old answer", async () => {
  let answer;
  const f = fixture({ onTurn: () => new Promise((resolve) => { answer = resolve; }) });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "첫 발언" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  answer({ text: "늦게 온 답변", conversationId: 42, messageId: 7 });
  await tick();
  assert.equal(f.played.length, 0);
  assert.equal(f.audioRequests.length, 0);
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
  f.session.close();
});

test("cancelling while microphone permission is pending releases a late stream", async () => {
  let grant;
  const track = { stop() { this.stopped = true; } };
  const f = fixture({ mediaDevices: { getUserMedia: () => new Promise((resolve) => { grant = resolve; }) } });
  const starting = f.session.start();
  f.session.close();
  grant({ getTracks: () => [track] });
  await starting;
  assert.equal(track.stopped, true);
  assert.equal(f.peer, undefined);
});

test("cancelling during signaling hangs up a late call without opening transport", async () => {
  let connect;
  const f = fixture({ connect: () => new Promise((resolve) => { connect = resolve; }) });
  const starting = f.session.start();
  await tick();
  f.session.close();
  connect({ id: "late-call", sdp: "v=0" });
  await starting;
  assert.deepEqual(f.disconnected, ["late-call"]);
  assert.equal(f.channel.closed, true);
});

test("muting disables tracks and drops outstanding answers", async () => {
  const f = fixture();
  await f.session.start();
  f.session.mute(true);
  assert.equal(f.track.enabled, false);
  assert.equal(f.states.at(-1), "muted");
  assert.ok(f.sent.some((e) => e.type === "input_audio_buffer.clear"));
  f.session.mute(false);
  assert.equal(f.track.enabled, true);
  f.session.close();
});

test("permission rejection reports an error and never opens signaling", async () => {
  const f = fixture({ mediaDevices: { getUserMedia: async () => { throw Object.assign(new Error(), { name: "NotAllowedError" }); } } });
  await f.session.start();
  assert.match(f.errors[0], /마이크 사용이 차단/);
  assert.equal(f.peer, undefined);
});

test("closing during answer generation prevents playback and later callbacks", async () => {
  let answer;
  const f = fixture({ onTurn: () => new Promise((resolve) => { answer = resolve; }) });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  f.session.close();
  const states = f.states.length;
  answer({ text: "이 답변은 재생하면 안 됩니다", conversationId: 42, messageId: 7 });
  await tick();
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
  assert.equal(f.states.length, states);
});

test("a verification rejection never plays audio or falls back to live generation", async () => {
  const f = fixture({ onAudio: async () => { throw new Error("화면 답변과 다른 음성이 생성되어 재생을 차단했습니다."); } });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  assert.equal(f.played.length, 0);
  assert.match(f.errors[0], /재생을 차단/);
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
});

test("interrupting a pending verified audio request aborts it and ignores late audio", async () => {
  let resolveAudio, signal;
  const f = fixture({ onAudio: (answer, controllerSignal) => {
    signal = controllerSignal;
    return new Promise((resolve) => { resolveAudio = resolve; });
  } });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  assert.equal(signal.aborted, true);
  resolveAudio(new Blob(["late"]));
  await tick();
  assert.equal(f.played.length, 0);
  f.session.close();
});
