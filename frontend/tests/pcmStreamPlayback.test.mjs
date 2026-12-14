import test from "node:test";
import assert from "node:assert/strict";
import { createPcmStream, pcmToFloat, playPcmStream, readSpeechResponse } from "../src/components/chat/pcmStreamPlayback.mjs";

const tick = () => new Promise((resolve) => setImmediate(resolve));
function fakeContext() {
    const starts = [];
    let stopped = 0;
    const context = {
        state: "running", currentTime: 0, destination: {},
        createBuffer: (channels, length, rate) => ({ duration: length / rate, copyToChannel() {} }),
        createBufferSource: () => ({ connect() {}, start(at) { starts.push(at); }, stop() { stopped++; } }),
    };
    return { context, starts, get stopped() { return stopped; } };
}

test("the stream yields chunks in order and ends or fails", async () => {
    const stream = createPcmStream();
    stream.push(new Uint8Array([1]));
    stream.push(new Uint8Array([2]));
    stream.end();
    const chunks = [];
    for await (const chunk of stream) chunks.push(chunk[0]);
    assert.deepEqual(chunks, [1, 2]);
    const failing = createPcmStream();
    failing.fail(new Error("끊김"));
    await assert.rejects(async () => { for await (const chunk of failing) void chunk; }, /끊김/);
});

test("16bit little-endian PCM becomes float samples and an odd byte is carried over", () => {
    const { samples, rest } = pcmToFloat(new Uint8Array([0x00, 0x40, 0x00, 0xc0, 0x7f]));
    assert.deepEqual([...samples], [0.5, -0.5]);
    assert.deepEqual([...rest], [0x7f]);
});

test("chunks are scheduled back to back and playback ends after the last chunk", async () => {
    const fake = fakeContext();
    const stream = createPcmStream();
    let started = 0;
    const done = playPcmStream({ context: fake.context, stream, signal: new AbortController().signal,
        onStart: () => { started++; }, setTimer: (resolve) => { resolve(); return 1; }, clearTimer: () => {} });
    stream.push(new Uint8Array(4800));
    await tick();
    stream.push(new Uint8Array(9600));
    stream.end();
    await done;
    assert.equal(started, 1);
    assert.equal(fake.starts.length, 2);
    assert.equal(fake.starts[0], 0.05);
    assert.ok(Math.abs(fake.starts[1] - (0.05 + 0.1)) < 1e-9);
});

test("aborting stops the sound right away even while waiting for the next chunk", async () => {
    const fake = fakeContext();
    const stream = createPcmStream();
    const controller = new AbortController();
    const done = playPcmStream({ context: fake.context, stream, signal: controller.signal });
    stream.push(new Uint8Array(4800));
    await tick();
    controller.abort();
    await done;
    assert.equal(fake.stopped, 1);
});

function speechResponse({ ok = true, chunks = [], headers = {}, json, failAfter } = {}) {
    let index = 0;
    return {
        ok,
        json: async () => json,
        headers: { get: (name) => headers[name] ?? null },
        body: {
            getReader: () => ({
                read: async () => {
                    if (failAfter != null && index === failAfter) throw new Error("connection lost");
                    return index < chunks.length ? { value: chunks[index++], done: false } : { done: true };
                },
            }),
        },
    };
}

test("readSpeechResponse streams the body and reads segment headers", async () => {
    const response = speechResponse({ chunks: [new Uint8Array([1, 2]), new Uint8Array([3, 4])],
        headers: { "X-Audio-Segments": "3", "X-Audio-Segment-End": "12" } });
    const segment = await readSpeechResponse(response);
    assert.equal(segment.segmentCount, 3);
    assert.equal(segment.segmentEnd, 12);
    const received = [];
    for await (const chunk of segment.pcm) received.push([...chunk]);
    assert.deepEqual(received, [[1, 2], [3, 4]]);
});

test("readSpeechResponse leaves the text end undefined when the header is missing", async () => {
    const segment = await readSpeechResponse(speechResponse({ headers: { "X-Audio-Segments": "1" } }));
    assert.equal(segment.segmentEnd, undefined);
});

test("readSpeechResponse throws the server message for a failed response", async () => {
    await assert.rejects(readSpeechResponse(speechResponse({ ok: false, json: { message: "볼 수 없는 답변이에요." } })),
        /볼 수 없는 답변이에요/);
});

test("readSpeechResponse fails the stream when the connection drops", async () => {
    const segment = await readSpeechResponse(speechResponse({ chunks: [new Uint8Array([1, 2])], failAfter: 1 }));
    await assert.rejects(async () => { for await (const chunk of segment.pcm) void chunk; }, /connection lost/);
});
