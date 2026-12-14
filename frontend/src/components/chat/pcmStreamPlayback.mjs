// TTS가 한국어를 읽는 대략적인 속도(초당 글자 수). 재생 길이를 아직 모를 때 글을 보여 주는 속도로 쓴다.
export const SPEECH_CHARS_PER_SECOND = 7.5;

// 서버가 TTS로 만드는 대로 보내는 PCM(24kHz·16bit·모노) 조각을 받아 두는 큐.
// for await로 읽으며, end() 뒤에는 남은 조각을 다 읽고 끝나고 fail() 뒤에는 그 오류를 던진다.
export function createPcmStream() {
    const chunks = [];
    let done = false;
    let error;
    let wake;
    const notify = () => { wake?.(); wake = undefined; };
    return {
        push(bytes) { if (!done) { chunks.push(bytes); notify(); } },
        end() { done = true; notify(); },
        fail(failure) { if (!done) { error = failure; done = true; notify(); } },
        async *[Symbol.asyncIterator]() {
            while (true) {
                if (chunks.length) { yield chunks.shift(); continue; }
                if (error) throw error;
                if (done) return;
                await new Promise((resolve) => { wake = resolve; });
            }
        },
    };
}

// 답변 음성 API의 fetch 응답을 재생할 구간으로 바꾼다. 본문(PCM)은 받는 대로 큐에 넣고, 다 받으면 end, 끊기면 fail로 알린다.
// 구간 수는 X-Audio-Segments, 이 구간이 끝나는 답변 글자 위치는 X-Audio-Segment-End 헤더로 온다(없으면 undefined).
// 실패 응답은 서버가 보낸 JSON의 message로 오류를 던진다.
export async function readSpeechResponse(response) {
    if (!response.ok) {
        const failure = await response.json().catch(() => ({}));
        throw new Error(failure.message ?? "답변 음성을 확인하지 못했습니다.");
    }
    const pcm = createPcmStream();
    const reader = response.body.getReader();
    void (async () => {
        try {
            while (true) {
                const { value, done } = await reader.read();
                if (done) break;
                if (value?.length) pcm.push(value);
            }
            pcm.end();
        } catch (failure) {
            pcm.fail(failure);
        }
    })();
    const end = response.headers.get("X-Audio-Segment-End");
    return { pcm, segmentCount: Number(response.headers.get("X-Audio-Segments") ?? 1),
        segmentEnd: end == null ? undefined : Number(end) };
}

// 16bit little-endian PCM을 Web Audio용 -1~1 실수로 바꾼다. 홀수 바이트는 다음 조각과 이어 붙이도록 돌려준다.
export function pcmToFloat(bytes) {
    const usable = bytes.length - (bytes.length % 2);
    const view = new DataView(bytes.buffer, bytes.byteOffset, usable);
    const samples = new Float32Array(usable / 2);
    for (let index = 0; index < samples.length; index++) samples[index] = view.getInt16(index * 2, true) / 32768;
    return { samples, rest: bytes.slice(usable) };
}

// 조각이 도착하는 대로 끊김 없이 이어 재생한다. 첫 조각을 재생 대기열에 넣을 때 onStart(progress)를 부르고,
// 마지막 조각까지 재생이 끝나면 끝난다. signal이 중단되면 재생 중인 소리를 바로 멈춘다.
// progress(글자 수)는 재생된 비율(0~1)이다. 전체 길이를 아직 모르면 읽는 속도로 어림한 길이와 받은 길이 중 긴 쪽을 쓴다.
export async function playPcmStream({ context, stream, signal, onStart, sampleRate = 24000,
    setTimer = setTimeout, clearTimer = clearTimeout }) {
    const sources = new Set();
    const stop = () => {
        for (const source of sources) { try { source.stop(); } catch { /* 이미 끝난 소리 */ } }
        sources.clear();
    };
    let aborted;
    const abortedPromise = new Promise((resolve) => { aborted = resolve; });
    const onAbort = () => { stop(); aborted({ done: true }); };
    signal.addEventListener("abort", onAbort, { once: true });
    if (signal.aborted) onAbort();
    let next = 0;
    let firstAt = 0;
    let ended = false;
    let carry = new Uint8Array(0);
    let started = false;
    const progress = (chars) => {
        const scheduled = next - firstAt;
        const total = ended ? scheduled : Math.max(scheduled, chars / SPEECH_CHARS_PER_SECOND);
        return total > 0 ? Math.min(1, Math.max(0, context.currentTime - firstAt) / total) : 0;
    };
    const iterator = stream[Symbol.asyncIterator]();
    try {
        if (context.state === "suspended") await context.resume?.();
        while (!signal.aborted) {
            const { value, done } = await Promise.race([iterator.next(), abortedPromise]);
            if (done || signal.aborted) break;
            const joined = new Uint8Array(carry.length + value.length);
            joined.set(carry);
            joined.set(value, carry.length);
            const { samples, rest } = pcmToFloat(joined);
            carry = rest;
            if (!samples.length) continue;
            const buffer = context.createBuffer(1, samples.length, sampleRate);
            buffer.copyToChannel(samples, 0);
            const source = context.createBufferSource();
            source.buffer = buffer;
            source.connect(context.destination);
            // 늦게 온 조각은 지금 바로, 제때 온 조각은 앞 조각이 끝나는 시점에 이어 붙인다.
            const at = Math.max(next, context.currentTime + 0.05);
            source.onended = () => sources.delete(source);
            source.start(at);
            sources.add(source);
            next = at + buffer.duration;
            if (!started) { started = true; firstAt = at; onStart?.(progress); }
        }
        if (signal.aborted) return;
        ended = true;
        // 마지막 조각의 재생이 끝날 때까지 기다린다.
        await new Promise((resolve) => {
            const timer = setTimer(resolve, Math.max(0, (next - context.currentTime) * 1000));
            abortedPromise.then(() => { clearTimer(timer); resolve(); });
        });
    } finally {
        signal.removeEventListener("abort", onAbort);
        if (signal.aborted) stop();
        void iterator.return?.();
    }
}
