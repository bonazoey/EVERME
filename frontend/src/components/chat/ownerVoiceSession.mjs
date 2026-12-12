import { playSegmentedAudio } from "./segmentedAudioPlayback.mjs";

// Continuous microphone transport; existing authenticated dialogue APIs still generate and save answers.
// onReveal(answer, end): 답변 글을 음성에 맞춰 보여 주도록 end 글자까지 공개한다. end가 null이면 전부 공개한다.
export function createOwnerVoiceSession({ connect, disconnect, onTurn, onAudio, onAudioStop, onInterrupt, onState, onError, onAudioError, onStream, onReveal,
  mediaDevices = navigator.mediaDevices, PeerConnection = RTCPeerConnection, createAudio = () => new Audio(),
  createUrl = (blob) => URL.createObjectURL(blob), revokeUrl = (url) => URL.revokeObjectURL(url),
  setTimer = setTimeout, clearTimer = clearTimeout }) {
  let closed = false;
  let stream;
  let peer;
  let channel;
  let audio;
  let callId;
  let expiry;
  let connectionTimer;
  let generation = 0;
  let playback;
  let audioStopping = Promise.resolve();
  let queue = Promise.resolve();
  const seen = new Set();
  const itemGenerations = new Map();
  const transcripts = new Map();
  // 답변 음성이 나오는 동안 시작된 발화. 전사를 보고 실제로 끼어든 말인지 판단한다.
  const bargeIns = new Set();
  const state = (value) => { if (!closed) onState(value); };
  const emit = (event) => {
    if (!closed && channel?.readyState === "open") channel.send(JSON.stringify(event));
  };
  function interrupt(cancelTurn = true) {
    generation++;
    if (cancelTurn) onInterrupt();
    const previous = playback;
    playback = undefined;
    if (previous) {
      previous.controller.abort();
      audio?.pause();
      if (audio) { audio.onended = null; audio.onerror = null; audio.removeAttribute("src"); }
      audioStopping = Promise.resolve(onAudioStop?.(previous.answer)).catch(() => {});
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
    if (audio) { audio.pause(); audio.srcObject = null; }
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
        // 답변 음성 중에는 소리만으로 멈추지 않는다. 맞장구·기침·스피커 반향으로 잘리지 않게 전사를 보고 정한다.
        if (playback) { bargeIns.add(event.item_id); break; }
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
          if (bargeIns.delete(itemId)) {
            // 의미 없는 말이면 재생을 그대로 두고, 실제 발화면 이제 멈추고 새 차례로 처리한다.
            if (isIncidentalSpeech(text, playback?.answer?.text)) {
              if (!playback && version === generation) state("listening");
              continue;
            }
            interrupt(false);
            version = generation;
            state("thinking");
          }
          if (!text) { if (version === generation) state("listening"); continue; }
          if (text.length > 8000) { fail("말씀이 너무 깁니다. 짧게 나누어 이야기해 주세요."); break; }
          queue = queue.then(async () => {
            if (closed) return;
            if (generation === version) state("thinking");
            const answer = await onTurn(text);
            if (closed || generation !== version) {
              if (answer) onReveal?.(answer, null);
              return;
            }
            if (!answer?.text?.trim() || !answer.conversationId || !answer.messageId) {
              fail("답변을 가져오지 못해 음성 대화를 종료했습니다. 대화 화면의 오류를 확인해 주세요.");
              return;
            }
            const current = { answer, controller: new AbortController() };
            playback = current;
            try {
              await playSegmentedAudio({ audio, signal: current.controller.signal,
                load: async (segment, signal) => {
                  await audioStopping;
                  if (signal.aborted) throw new DOMException("Aborted", "AbortError");
                  return onAudio(answer, signal, segment);
                }, createUrl, revokeUrl,
                onPlaying: (index, value) => {
                  if (playback !== current || closed) return;
                  state("replying");
                  // 재생을 시작한 구간까지 답변 글을 보여 준다. 위치를 모르면 전부 보여 준다.
                  onReveal?.(answer, Number.isFinite(value?.segmentEnd) ? value.segmentEnd : null);
                },
              });
              onReveal?.(answer, null);
              if (playback === current && !closed) {
                playback = undefined;
                state("listening");
              }
            } catch (failure) {
              onReveal?.(answer, null);
              if (!closed && playback === current && generation === version) {
                playback = undefined;
                current.controller.abort();
                audioStopping = Promise.resolve(onAudioStop?.(answer)).catch(() => {});
                state("listening");
                onAudioError?.(failure.message ?? "답변 음성을 재생하지 못했습니다. 다시 말씀하거나 스피커 버튼으로 재생해 주세요.");
              }
            }
          }).catch(() => fail("답변을 처리하지 못해 음성 대화를 종료했습니다. 다시 시작해 주세요."));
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
      // Report autoplay failures explicitly instead of leaving a connected but silent call.
      audio = createAudio();
      audio.autoplay = true;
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
