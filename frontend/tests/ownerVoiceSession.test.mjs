import test from "node:test";
import assert from "node:assert/strict";
import { createOwnerVoiceSession, isIncidentalSpeech, wordEnd } from "../src/components/chat/ownerVoiceSession.mjs";

const tick = () => new Promise((resolve) => setImmediate(resolve));
function fixture(overrides = {}) {
  const sent = [], states = [], errors = [], audioErrors = [], turns = [], disconnected = [], audioRequests = [], played = [];
  // 기본 재생: 받은 구간(pcm)을 기록하고 finishPlayback()이나 중단 때까지 재생 중으로 둔다.
  let finishPlayback;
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
    onAudio: async (answer) => { audioRequests.push(answer); return { pcm: "answer audio", segmentCount: 1 }; },
    onInterrupt: () => {}, onState: (state) => states.push(state), onError: (error) => errors.push(error),
    onAudioError: (error) => audioErrors.push(error),
    mediaDevices: { getUserMedia: async () => stream }, PeerConnection: Peer,
    playStream: async (value, signal, onStart) => {
      played.push(value.pcm);
      onStart?.(() => null);
      await new Promise((resolve) => { finishPlayback = resolve; signal.addEventListener("abort", resolve, { once: true }); });
    },
    createAudioContext: () => ({ close: async () => {} }),
    setTimer: () => 1, clearTimer: () => {}, ...overrides,
  });
  const event = (data) => channel.onmessage({ data: JSON.stringify(data) });
  return { session, event, sent, states, errors, audioErrors, turns, disconnected, audioRequests, played, track, channel,
    finishPlayback: () => finishPlayback?.(), get peer() { return peer; } };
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
  assert.deepEqual(f.played, ["answer audio"]);
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "중복" });
  await tick();
  assert.equal(f.turns.length, 1);
  f.session.close();
  assert.equal(f.track.stopped, true);
  assert.equal(f.peer.closed, true);
  assert.deepEqual(f.disconnected, ["local-id"]);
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

test("an audio generation failure never plays audio or falls back to live generation", async () => {
  const f = fixture({ onAudio: async () => { throw new Error("AI 응답 음성을 만들지 못했습니다."); } });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  assert.equal(f.played.length, 0);
  assert.match(f.audioErrors[0], /음성을 만들지 못했습니다/);
  assert.deepEqual(f.errors, []);
  assert.equal(f.states.at(-1), "listening");
  assert.notEqual(f.track.stopped, true);
  assert.ok(!f.sent.some((e) => e.type === "response.create"));
});

test("an audio generation failure does not prevent the next voice turn from playing", async () => {
  let requests = 0;
  const f = fixture({ onAudio: async () => {
    if (++requests === 1) throw new Error("AI 응답 음성을 만들지 못했습니다.");
    return { pcm: "answer", segmentCount: 1 };
  } });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "첫 발언" });
  await tick();
  assert.equal(f.audioErrors.length, 1);
  assert.deepEqual(f.disconnected, []);
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "다음 발언" });
  await tick();
  assert.deepEqual(f.turns, ["첫 발언", "다음 발언"]);
  assert.equal(f.played.length, 1);
  assert.equal(f.states.at(-1), "replying");
  assert.deepEqual(f.errors, []);
  f.session.close();
});

test("interrupting a pending audio request aborts it and ignores late audio", async () => {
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
  assert.equal(signal.aborted, false);
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "잠깐만요 다른 얘기" });
  assert.equal(signal.aborted, true);
  resolveAudio(new Blob(["late"]));
  await tick();
  assert.equal(f.played.length, 0);
  f.session.close();
});

test("late transcripts are retained in speech order rather than discarded", async () => {
  const f = fixture();
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "두 번째" });
  await tick();
  assert.deepEqual(f.turns, []);
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "첫 번째" });
  await tick();
  assert.deepEqual(f.turns, ["첫 번째", "두 번째"]);
  assert.equal(f.audioRequests.length, 1);
  f.session.close();
});

test("backchannels and echoed answer audio during playback do not cut the answer", async () => {
  let resolveAudio, signal;
  const f = fixture({
    onTurn: async (text) => { f.turns.push(text); return { text: "오늘 산책은 어땠는지 궁금해요.", conversationId: 42, messageId: 7 }; },
    onAudio: (answer, controllerSignal) => {
      signal = controllerSignal;
      return new Promise((resolve) => { resolveAudio = resolve; });
    },
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "음." });
  f.event({ type: "input_audio_buffer.speech_started", item_id: "three" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "three", transcript: "산책은 어땠는지" });
  await tick();
  assert.equal(signal.aborted, false);
  assert.deepEqual(f.turns, ["안녕"]);
  resolveAudio({ pcm: "ok", segmentCount: 1 });
  await tick();
  assert.equal(f.played.length, 1);
  f.session.close();
});

test("incidental speech detection keeps real requests", () => {
  assert.equal(isIncidentalSpeech("네.", ""), true);
  assert.equal(isIncidentalSpeech("", ""), true);
  assert.equal(isIncidentalSpeech("그만해", "다른 답변"), false);
  assert.equal(isIncidentalSpeech("다른 얘기 하자", "오늘 날씨가 좋아요"), false);
  assert.equal(isIncidentalSpeech("날씨가 좋아", "오늘 날씨가 좋아요"), true);
});

// 스트리밍 첫 구간: playStream이 재생을 맡고, finish()로 그 구간 재생을 끝낸다.
function streamedFirstSegment() {
  const streams = [];
  let finish;
  const playStream = async (value, signal, onStart) => {
    streams.push(value.pcm);
    onStart();
    await new Promise((resolve) => { finish = resolve; signal.addEventListener("abort", resolve, { once: true }); });
  };
  return { streams, playStream, finish: () => finish() };
}

test("the streamed first segment plays before the answer is saved and later segments use the saved answer", async () => {
  let save;
  const requests = [];
  const first = streamedFirstSegment();
  const early = { segmentEnd: 4, stream: "first-segment-stream", text: "첫 문장." };
  const f = fixture({
    onTurn: (text, onEarlyAudio) => { onEarlyAudio(early); return new Promise((resolve) => { save = resolve; }); },
    onAudio: async (answer, signal, segment) => { requests.push({ answer, segment }); return { pcm: `segment-${segment}` }; },
    playStream: first.playStream,
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  assert.deepEqual(first.streams, ["first-segment-stream"]);
  assert.equal(f.states.at(-1), "replying");
  assert.deepEqual(requests, []);
  const saved = { text: "첫 문장. 다음 문장.", conversationId: 42, messageId: 7, initialAudio: { streamed: true, segmentCount: 2 } };
  save(saved);
  await tick();
  assert.deepEqual(requests, [{ answer: saved, segment: 1 }]);
  first.finish();
  await tick();
  assert.deepEqual(first.streams, ["first-segment-stream", "segment-1"]);
  first.finish();
  await tick();
  assert.equal(f.states.at(-1), "listening");
  f.session.close();
});

test("a failed save stops the streamed first segment and keeps the voice conversation", async () => {
  let save;
  const first = streamedFirstSegment();
  const f = fixture({
    onTurn: (text, onEarlyAudio) => {
      onEarlyAudio({ segmentEnd: 4, stream: "first-segment-stream", text: "첫 문장." });
      return new Promise((resolve) => { save = resolve; });
    },
    playStream: first.playStream,
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  assert.equal(f.states.at(-1), "replying");
  save(false);
  await tick();
  assert.equal(f.states.at(-1), "listening");
  assert.deepEqual(f.errors, []);
  assert.deepEqual(f.audioErrors, []);
  f.session.close();
});

test("the answer text is revealed gradually with the playback progress of each segment", async () => {
  const reveals = [];
  const timers = [];
  let fraction = 0;
  const f = fixture({
    onTurn: (text, onEarlyAudio) => {
      onEarlyAudio({ segmentEnd: 11, stream: "first-segment-stream", text: "ab cd ef gh" });
      return new Promise(() => {});
    },
    playStream: async (value, signal, onStart) => {
      onStart(() => fraction);
      await new Promise((resolve) => signal.addEventListener("abort", resolve, { once: true }));
    },
    onReveal: (answer, end) => reveals.push(end),
    setTimer: (callback) => { timers.push(callback); return timers.length; },
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "안녕" });
  await tick();
  // 읽기 시작한 어절은 통째로 보인다.
  assert.deepEqual(reveals, [2]);
  fraction = 0.5;
  timers.at(-1)();
  fraction = 1;
  timers.at(-1)();
  assert.deepEqual(reveals, [2, 8, 11]);
  const pending = timers.length;
  f.session.close();
  assert.equal(timers.length, pending);
});

test("the revealed position extends to the end of the word being read", () => {
  assert.equal(wordEnd("안녕 하세요 반가워요", 0, 11), 2);
  assert.equal(wordEnd("안녕 하세요 반가워요", 4, 11), 6);
  assert.equal(wordEnd("안녕 하세요 반가워요", 8, 11), 11);
  assert.equal(wordEnd("안녕 하세요 반가워요", 11, 11), 11);
  assert.equal(wordEnd("안녕 하세요 반가워요", 4, 5), 5);
});

test("a backchannel while the answer is still being generated does not discard that answer", async () => {
  let answer;
  const f = fixture({ onTurn: (text) => { f.turns.push(text); return new Promise((resolve) => { answer = resolve; }); } });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "대한민국에 대해 말해줘" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "input_audio_buffer.speech_stopped", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "아." });
  await tick();
  answer({ text: "대한민국은 동아시아의 나라야.", conversationId: 42, messageId: 7 });
  await tick();
  assert.deepEqual(f.turns, ["대한민국에 대해 말해줘"]);
  assert.equal(f.played.length, 1);
  f.session.close();
});


test("speech added while the answer is pending cancels it and re-asks both utterances together", async () => {
  let interruptions = 0;
  const pending = [];
  const f = fixture({
    onInterrupt: () => { interruptions++; pending.shift()?.(false); },
    onTurn: (text) => { f.turns.push(text); return new Promise((resolve) => { pending.push(resolve); }); },
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "대한민국에 대해 말해줘" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "짧게" });
  await tick();
  assert.equal(interruptions, 1);
  assert.deepEqual(f.turns, ["대한민국에 대해 말해줘", "대한민국에 대해 말해줘 짧게"]);
  pending.shift()({ text: "짧은 답변", conversationId: 42, messageId: 8 });
  await tick();
  assert.equal(f.played.length, 1);
  assert.deepEqual(f.errors, []);
  f.session.close();
});

test("if the pending answer was already saved, only the added utterance is asked", async () => {
  const pending = [];
  const f = fixture({
    onTurn: (text) => { f.turns.push(text); return new Promise((resolve) => { pending.push(resolve); }); },
  });
  await f.session.start();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "one" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "one", transcript: "첫 발언" });
  await tick();
  f.event({ type: "input_audio_buffer.speech_started", item_id: "two" });
  f.event({ type: "conversation.item.input_audio_transcription.completed", item_id: "two", transcript: "다른 질문이야" });
  pending.shift()({ text: "이미 저장된 답변", conversationId: 42, messageId: 7 });
  await tick();
  await tick();
  assert.deepEqual(f.turns, ["첫 발언", "다른 질문이야"]);
  assert.equal(f.played.length, 0);
  f.session.close();
});
