import { playSegmentedAudio } from "./segmentedAudioPlayback.mjs";
import { playPcmStream, SPEECH_CHARS_PER_SECOND } from "./pcmStreamPlayback.mjs";

// 공개 위치(position)를 어절 끝까지 늘린다. 읽기 시작한 어절은 통째로 보여 한 글자씩 끊겨 보이지 않게 한다. end를 넘지 않는다.
export function wordEnd(text, position, end) {
  if (position >= end) return end;
  const match = /\s/.exec((text ?? "").slice(position, end));
  return match ? position + match.index : end;
}

// Continuous microphone transport; existing authenticated dialogue APIs still generate and save answers.
// onReveal(answer, end): 답변 글을 음성에 맞춰 보여 주도록 end 글자까지 공개한다. end가 null이면 전부 공개한다.
export function createOwnerVoiceSession({ connect, disconnect, onTurn, onAudio, onInterrupt, onState, onError, onAudioError, onStream, onReveal,
  mediaDevices = navigator.mediaDevices, PeerConnection = RTCPeerConnection,
  createAudioContext = () => new AudioContext(), playStream,
  setTimer = setTimeout, clearTimer = clearTimeout }) {
  let closed = false;
  let stream;
  let peer;
  let channel;
  // 답변 음성은 서버가 TTS로 만드는 대로 보내는 PCM 조각을 Web Audio로 이어 재생한다.
  let audioContext;
  const playSpeech = playStream
    ?? ((value, signal, onStart) => playPcmStream({ context: audioContext, stream: value.pcm, signal, onStart }));
  let callId;
  let expiry;
  let connectionTimer;
  let generation = 0;
  let playback;
  let queue = Promise.resolve();
  const seen = new Set();
  const itemGenerations = new Map();
  const transcripts = new Map();
  // 답변을 기다리거나 답변 음성이 나오는 동안 시작된 발화(값: 음성이 나오는 중에 시작했는지).
  // 전사를 보고 실제로 끼어든 말인지 판단한다.
  const bargeIns = new Map();
  // 처리 중(답변 대기·재생)인 차례 수
  let activeTurns = 0;
  // 답변을 기다리는 중(아직 소리가 나기 전)인 차례. 이때 이어서 한 말은 이 차례와 합쳐 다시 묻는다.
  let waiting;
  const state = (value) => { if (!closed) onState(value); };
  // 재생 중인 구간의 글을 소리에 맞춰 조금씩 보여 준다. 이전 구간 끝(start)부터 이 구간 끝(end)까지를 재생 비율만큼 연다.
  // 재생 비율을 모르면 읽는 속도로 어림한다. 구간이 바뀌거나 재생이 끝나면 멈춘다.
  function revealWhilePlaying(current, end, progress) {
    const start = Math.min(current.revealedEnd ?? 0, end);
    current.revealedEnd = end;
    clearTimer(current.revealTimer);
    const length = Math.max(1, end - start);
    const startedAt = Date.now();
    const tick = () => {
      if (playback !== current || closed || current.revealedEnd !== end) return;
      let fraction = progress?.(length);
      if (fraction == null) fraction = Math.min(1, ((Date.now() - startedAt) / 1000) * SPEECH_CHARS_PER_SECOND / length);
      onReveal?.(current.answer, wordEnd(current.text, start + Math.round((end - start) * fraction), end));
      if (fraction < 1) current.revealTimer = setTimer(tick, 80);
    };
    tick();
  }
  const emit = (event) => {
    if (!closed && channel?.readyState === "open") channel.send(JSON.stringify(event));
  };
  function interrupt(cancelTurn = true) {
    generation++;
    if (cancelTurn) onInterrupt();
    const previous = playback;
    playback = undefined;
    if (previous) {
      clearTimer(previous.revealTimer);
      previous.controller.abort();
      // 끊긴 답변의 남은 글은 바로 모두 보여 준다.
      onReveal?.(previous.answer, null);
    }
  }
  function close() {
    if (closed) return;
    interrupt();
    closed = true;
    clearTimer(expiry);
    clearTimer(connectionTimer);
    stream?.getTracks().forEach((track) => track.stop());
    channel?.close();
    peer?.close();
    void audioContext?.close?.().catch?.(() => {});
    if (callId) void disconnect(callId).catch(() => {});
  }
  function fail(message) {
    if (closed) return;
    close();
    onError(message);
  }
  function handle(event) {
    if (closed) return;
    switch (event.type) {
      case "input_audio_buffer.speech_started":
        itemGenerations.set(event.item_id, generation);
        // 답변을 기다리거나 음성이 나오는 중에는 소리만으로 멈추지 않는다. 맞장구("아", "음")·기침·스피커 반향으로
        // 진행 중인 답변이 버려지거나 잘리지 않게 전사를 보고 정한다.
        if (playback || activeTurns > 0) { bargeIns.set(event.item_id, Boolean(playback)); break; }
        interrupt(false);
        itemGenerations.set(event.item_id, generation);
        state("speaking");
        break;
      case "input_audio_buffer.speech_stopped":
        if (!bargeIns.has(event.item_id)) state("thinking");
        break;
      case "conversation.item.input_audio_transcription.completed": {
        if (seen.has(event.item_id)) break;
        seen.add(event.item_id);
        transcripts.set(event.item_id, event.transcript?.trim() ?? "");
        // Transcription completion can arrive out of order. Keep every utterance in speech order.
        for (const [itemId, recorded] of itemGenerations) {
          if (!transcripts.has(itemId)) break;
          const text = transcripts.get(itemId);
          transcripts.delete(itemId);
          itemGenerations.delete(itemId);
          let version = recorded;
          let turnText = () => text;
          if (bargeIns.has(itemId)) {
            const duringPlayback = bargeIns.get(itemId);
            bargeIns.delete(itemId);
            // 의미 없는 말이면 진행 중인 답변을 그대로 둔다.
            if (isIncidentalSpeech(text, playback?.text)) {
              if (!playback && activeTurns === 0 && version === generation) state("listening");
              continue;
            }
            // 답변을 기다리는 중(소리가 나기 전)에 이어서 한 말이면 기다리던 요청을 취소하고 앞 발언과 합쳐 다시 묻는다.
            // 취소가 닿기 전에 앞 답변이 이미 저장됐으면 이어서 한 말만 묻는다.
            // 이미 음성이 나오는 중이면 재생을 멈추고 새 차례로 처리한다.
            if (!duringPlayback && waiting && !playback) {
              const previous = waiting;
              waiting = undefined;
              interrupt();
              const added = text;
              turnText = () => (previous.saved ? added : `${previous.text} ${added}`);
            } else if (playback) {
              interrupt(false);
            }
            version = generation;
            state("thinking");
          }
          if (!text) { if (version === generation) state("listening"); continue; }
          if (text.length > 8000) { fail("말씀이 너무 깁니다. 짧게 나누어 이야기해 주세요."); break; }
          activeTurns++;
          queue = queue.then(async () => {
            if (closed) return;
            if (generation === version) state("thinking");
            const text = turnText();
            const turn = { text, saved: false };
            waiting = turn;
            // 저장 전에 첫 구간 음성이 오면 답변 저장을 기다리지 않고 바로 재생한다.
            let early;
            let earlyArrived;
            const earlyReady = new Promise((resolve) => { earlyArrived = resolve; });
            const answerReady = Promise.resolve(onTurn(text, (audio) => {
              if (early) return;
              early = audio;
              earlyArrived();
            }));
            const answerSettled = answerReady.then((answer) => answer, () => null);
            await Promise.race([earlyReady, answerSettled]);
            if (closed || generation !== version) {
              const answer = await answerSettled;
              if (answer) { turn.saved = true; onReveal?.(answer, null); }
              return;
            }
            let answer = null;
            if (!early) {
              answer = await answerSettled;
              if (closed || generation !== version) {
                if (answer) { turn.saved = true; onReveal?.(answer, null); }
                return;
              }
              // 저장에 실패한 답변(false)은 대화 화면이 오류를 보여 주므로 음성 대화는 이어서 듣는다.
              if (!answer) { state("listening"); return; }
              if (!answer.text?.trim() || !answer.conversationId || !answer.messageId) {
                fail("답변을 가져오지 못해 음성 대화를 종료했습니다. 대화 화면의 오류를 확인해 주세요.");
                return;
              }
            }
            const current = { answer, text: answer?.text ?? early?.text ?? "", controller: new AbortController() };
            if (waiting === turn) waiting = undefined;
            playback = current;
            if (early) {
              // 저장이 실패하면 먼저 재생하던 첫 구간을 멈춘다. 대화 화면은 저장되지 않은 답변을 지우고 오류를 보여 준다.
              void answerSettled.then((saved) => {
                if (playback !== current || closed) return;
                if (saved?.text?.trim() && saved.conversationId && saved.messageId) {
                  current.answer = saved;
                  current.text = saved.text;
                  return;
                }
                playback = undefined;
                current.controller.abort();
                onReveal?.(saved, null);
                state("listening");
              });
            }
            // 저장된 답변이 있어야 이어지는 구간을 불러올 수 있다.
            const savedAnswer = async () => {
              const saved = await answerSettled;
              if (!saved?.conversationId || !saved.messageId) throw new DOMException("Aborted", "AbortError");
              return saved;
            };
            try {
              await playSegmentedAudio({ signal: current.controller.signal,
                load: async (segment, signal) => {
                  // 첫 구간은 서버가 TTS로 만드는 대로 보내는 조각을 바로 재생한다.
                  if (segment === 0 && early) {
                    return { pcm: early.stream, segmentEnd: early.segmentEnd,
                      segmentCount: answerSettled.then((saved) => saved?.initialAudio?.segmentCount ?? 1) };
                  }
                  return onAudio(answer ?? await savedAnswer(), signal, segment);
                }, playStream: playSpeech,
                onPlaying: (index, value, progress) => {
                  if (playback !== current || closed) return;
                  state("replying");
                  // 재생 중인 구간의 글을 소리에 맞춰 흘려 보여 준다. 구간 끝 위치를 모르면 전부 보여 준다.
                  if (Number.isFinite(value?.segmentEnd)) revealWhilePlaying(current, value.segmentEnd, progress);
                  else onReveal?.(current.answer, null);
                },
              });
              // 첫 구간만 먼저 재생한 경우 저장이 끝나야 다음 차례 요청을 보낼 수 있다.
              await answerSettled;
              if (playback === current && !closed) {
                onReveal?.(current.answer, null);
                playback = undefined;
                state("listening");
              }
            } catch (failure) {
              await answerSettled;
              if (!closed && playback === current && generation === version) {
                onReveal?.(current.answer, null);
                playback = undefined;
                current.controller.abort();
                state("listening");
                onAudioError?.(failure.message ?? "답변 음성을 재생하지 못했습니다. 다시 말씀하거나 스피커 버튼으로 재생해 주세요.");
              }
            }
          }).catch(() => fail("답변을 처리하지 못해 음성 대화를 종료했습니다. 다시 시작해 주세요."))
            // 큐는 한 차례씩 처리하므로, 끝난 차례의 대기 표시를 지운다.
            .finally(() => { activeTurns--; waiting = undefined; });
        }
        break;
      }
      case "conversation.item.input_audio_transcription.failed":
        fail("음성을 인식하지 못했습니다. 마이크를 확인한 뒤 다시 시작해 주세요.");
        break;
      case "error":
        // Cancellation can race with a response finishing; that benign race must not end the call.
        if (!["response_cancel_not_active", "response_not_found"].includes(event.error?.code)) {
          fail("음성 연결 중 오류가 발생했습니다. 다시 시작해 주세요.");
        }
        break;
    }
  }
  async function start() {
    state("connecting");
    try {
      // 클릭으로 시작한 지금 만들어야 브라우저 자동 재생 정책에 막히지 않는다.
      audioContext = createAudioContext();
      stream = await mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
      if (closed) { stream.getTracks().forEach((track) => track.stop()); return; }
      onStream?.(stream);
      peer = new PeerConnection();
      // Remote WebRTC audio is intentionally never attached to a player: only TTS audio of the saved answer may play.
      peer.onconnectionstatechange = () => {
        if (["failed", "disconnected"].includes(peer.connectionState)) fail("음성 연결이 끊어졌습니다. 다시 시작해 주세요.");
      };
      stream.getTracks().forEach((track) => {
        track.onended = () => fail("마이크 연결이 종료됐습니다. 장치를 확인해 주세요.");
        peer.addTrack(track, stream);
      });
      channel = peer.createDataChannel("oai-events");
      channel.onmessage = ({ data }) => {
        try { handle(JSON.parse(data)); } catch { fail("음성 연결 응답을 처리하지 못했습니다."); }
      };
      channel.onopen = () => { clearTimer(connectionTimer); state("listening"); };
      channel.onclose = () => { if (!closed) fail("음성 연결이 종료됐습니다. 다시 시작해 주세요."); };
      channel.onerror = () => fail("음성 연결 중 오류가 발생했습니다.");
      connectionTimer = setTimer(() => fail("음성 연결 시간이 초과됐습니다. 다시 시도해 주세요."), 60000);
      const offer = await peer.createOffer();
      if (closed) return;
      await peer.setLocalDescription(offer);
      const session = await connect(offer.sdp);
      callId = session.id;
      if (closed) { void disconnect(callId).catch(() => {}); return; }
      await peer.setRemoteDescription({ type: "answer", sdp: session.sdp });
      expiry = setTimer(() => fail("15분 음성 대화가 종료됐습니다. 계속하려면 다시 시작해 주세요."), 14 * 60000 + 50000);
    } catch (failure) {
      const messages = {
        NotAllowedError: "마이크 사용이 차단됐습니다. Chrome 사이트 설정과 Windows 마이크 권한을 확인해 주세요.",
        NotFoundError: "연결된 마이크를 찾지 못했습니다.",
        NotReadableError: "마이크를 사용할 수 없습니다. 다른 앱의 사용과 장치 연결을 확인해 주세요.",
      };
      fail(messages[failure.name] ?? failure.response?.data?.message ?? "실시간 음성 대화를 시작하지 못했습니다.");
    }
  }
  function mute(value) {
    stream?.getAudioTracks().forEach((track) => { track.enabled = !value; });
    if (value) {
      interrupt();
      emit({ type: "input_audio_buffer.clear" });
    }
    state(value ? "muted" : "listening");
  }
  return { start, close, mute };
}

// 답변 음성 중 들린 말 중 끼어들기로 보지 않을 말: 빈 전사, 한 글자, 맞장구, 스피커로 나온 답변이 다시 들어온 반향.
const BACKCHANNELS = new Set(["음", "으음", "음음", "네", "네네", "예", "응", "응응", "어", "아", "아하", "오", "그래", "그렇구나", "맞아", "맞아요"]);
export function isIncidentalSpeech(text, answer = "") {
  const normalize = (value) => value.toLowerCase().replace(/[\p{P}\p{S}\s]/gu, "");
  const heard = normalize(text ?? "");
  if (heard.length < 2 || BACKCHANNELS.has(heard)) return true;
  return heard.length >= 4 && normalize(answer ?? "").includes(heard);
}
