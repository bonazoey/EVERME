"use client";

import { useEffect, useRef, useState } from "react";
import Icon from "@/components/Icon";
import { connectOwnerRealtime, disconnectOwnerRealtime, getOwnerMessageAudio, stopOwnerMessageAudio } from "@/app/apis/conversationApi";
import { createOwnerVoiceSession } from "./ownerVoiceSession.mjs";

const voiceLabels = {
  connecting: "음성 연결 중…", listening: "듣고 있어요", speaking: "말씀을 듣고 있어요",
  thinking: "답변을 준비하고 있어요", replying: "답변하고 있어요", muted: "마이크가 꺼져 있어요",
};

// 음성 대화 API 기본값: 소유자 대화. 대변인 대화는 voiceApi prop으로 같은 모양의 함수를 넘긴다.
const ownerVoiceApi = {
  connect: connectOwnerRealtime, disconnect: disconnectOwnerRealtime,
  audio: getOwnerMessageAudio, stopAudio: stopOwnerMessageAudio,
};

const buttonInteraction = "cursor-pointer transition-[background-color,box-shadow,scale] duration-200 ease-out enabled:hover:scale-105 enabled:hover:shadow-sm enabled:active:scale-95 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-green focus-visible:ring-offset-2 disabled:cursor-not-allowed disabled:opacity-50 motion-reduce:transition-none motion-reduce:hover:scale-100 motion-reduce:active:scale-100";
const lightButtonInteraction = `${buttonInteraction} enabled:hover:bg-green-light enabled:active:bg-green-light`;
const greenButtonInteraction = `${buttonInteraction} enabled:hover:bg-[color-mix(in_srgb,var(--green)_88%,black)] enabled:active:bg-[color-mix(in_srgb,var(--green)_78%,black)]`;

export default function ChatInput({ jwt, onSend, onStop, onVoiceTurn, onVoiceStart, onVoiceEnd, onVoiceReveal,
  voiceApi = ownerVoiceApi, generating = false, disabled = false }) {
  const [message, setMessage] = useState("");
  const [voiceState, setVoiceState] = useState(null);
  const [muted, setMuted] = useState(false);
  const [seconds, setSeconds] = useState(0);
  const [error, setError] = useState("");
  const [micStream, setMicStream] = useState(null);
  const inputRef = useRef(null);
  const finishRef = useRef(null);
  const voiceRef = useRef(null);
  const voiceActive = voiceState !== null;
  useEffect(() => () => {
    voiceRef.current?.close();
    voiceRef.current = null;
  }, []);
  useEffect(() => {
    if (!voiceActive) return;
    finishRef.current?.focus({ preventScroll: true });
    const timer = setInterval(() => setSeconds((value) => value + 1), 1000);
    const leave = () => voiceRef.current?.close();
    window.addEventListener("pagehide", leave);
    return () => { clearInterval(timer); window.removeEventListener("pagehide", leave); };
  }, [voiceActive]);

  function finishVoice() {
    voiceRef.current?.close();
    voiceRef.current = null;
    setVoiceState(null);
    setMicStream(null);
    setMuted(false);
    onVoiceEnd?.();
    requestAnimationFrame(() => inputRef.current?.focus({ preventScroll: true }));
  }
  function startVoice() {
    if (voiceRef.current || disabled || generating || !onVoiceTurn) return;
    setError("");
    if (!jwt) { setError("로그인 후 음성 대화를 시작해 주세요."); return; }
    if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
      setError("마이크는 HTTPS 또는 localhost에서 사용할 수 있습니다."); return;
    }
    if (typeof RTCPeerConnection === "undefined") {
      setError("이 브라우저는 실시간 음성 대화를 지원하지 않습니다."); return;
    }
    onVoiceStart?.();
    setSeconds(0);
    setMuted(false);
    const session = createOwnerVoiceSession({
      connect: async (sdp) => (await voiceApi.connect(jwt, sdp)).data,
      disconnect: (id) => voiceApi.disconnect(jwt, id),
      onAudio: async (answer, signal, segment) => {
        try {
          if (segment === 0 && answer.initialAudio) {
            if (answer.initialAudio.error) throw new Error(answer.initialAudio.error);
            const bytes = Uint8Array.from(atob(answer.initialAudio.wav), (character) => character.charCodeAt(0));
            return { blob: new Blob([bytes], { type: "audio/wav" }), segmentCount: answer.initialAudio.segmentCount,
              segmentEnd: answer.initialAudio.segmentEnd };
          }
          const response = await voiceApi.audio(jwt, answer.conversationId, answer.messageId, signal, segment);
          const segmentEnd = Number(response.headers["x-audio-segment-end"]);
          return { blob: response.data, segmentCount: Number(response.headers["x-audio-segments"] ?? 1),
            segmentEnd: Number.isFinite(segmentEnd) && response.headers["x-audio-segment-end"] != null ? segmentEnd : undefined };
        } catch (failure) {
          const body = failure.response?.data;
          if (body instanceof Blob) {
            const detail = await body.text().then((text) => JSON.parse(text)).catch(() => ({}));
            throw new Error(detail.message ?? "답변 음성을 확인하지 못했습니다.");
          }
          throw failure;
        }
      },
      onReveal: (answer, end) => onVoiceReveal?.(end),
      onAudioStop: (answer) => voiceApi.stopAudio(jwt, answer.conversationId, answer.messageId),
      onTurn: onVoiceTurn, onInterrupt: () => onStop?.(),
      onState: (state) => { setVoiceState(state); if (state === "speaking" || state === "replying") setError(""); },
      onStream: setMicStream,
      onAudioError: setError,
      onError: (text) => { setError(text); finishVoice(); },
    });
    voiceRef.current = session;
    void session.start();
  }
  async function send() {
    if (voiceRef.current || disabled || generating) return;
    const text = message.trim();
    if (!text) return;
    const draft = message;
    setMessage("");
    inputRef.current?.focus({ preventScroll: true });
    try {
      const sent = await onSend(text);
      if (sent === false) setMessage((current) => current || draft);
    } catch (failure) {
      setMessage((current) => current || draft);
      throw failure;
    }
  }
  return <>
    <div
      className="w-full max-w-200 mx-auto h-19 flex items-center gap-3 bg-white shadow-[0_7px_22px_#17212b14] border border-line rounded-[38px] p-3 mb-3.5 has-[input:focus]:border-green has-[input:focus]:ring-2 has-[input:focus]:ring-green-light [&_input]:flex-1 [&_input]:min-w-0 [&_input]:min-h-12.5 [&_input]:rounded-[25px] [&_input]:border-0 [&_input]:p-[4px_8px] [&_input]:bg-transparent [&_input]:text-ink"
      onKeyDown={(event) => {
        if (voiceActive && event.key === "Escape") { event.preventDefault(); finishVoice(); }
      }}>
      {voiceActive ? <>
        <div className="min-w-0 flex-1 text-green">
          <VoiceWaveform stream={micStream} muted={muted} />
          <span role="status" aria-live="polite" className="sr-only">{voiceLabels[muted ? "muted" : voiceState]}</span>
          {!["listening", "speaking"].includes(voiceState) && <span aria-hidden="true" className="block truncate text-[10px] leading-3">
            {voiceLabels[muted ? "muted" : voiceState]}
          </span>}
        </div>
        <span className="shrink-0 text-xs tabular-nums text-green" aria-label="음성 대화 경과 시간">
          {String(Math.floor(seconds / 60)).padStart(2, "0")}:{String(seconds % 60).padStart(2, "0")}
        </span>
        <button type="button" disabled={voiceState === "connecting"} aria-pressed={muted}
          aria-label={muted ? "마이크 켜기" : "마이크 끄기"} title={muted ? "마이크 켜기" : "마이크 끄기"}
          className={`size-11 shrink-0 rounded-full flex items-center justify-center bg-surface text-green ${lightButtonInteraction}`}
          onClick={() => { voiceRef.current?.mute(!muted); setMuted(!muted); }}>
          {muted ? <Icon name="stop" /> : <Icon name="mic" />}
        </button>
        <button ref={finishRef} type="button" onClick={finishVoice} aria-label="음성 대화 종료" title="음성 대화 종료"
          className={`size-11 shrink-0 rounded-full flex items-center justify-center bg-green text-white text-2xl ${greenButtonInteraction}`}>×</button>
      </> : <>
        <input autoComplete="off" ref={inputRef} disabled={disabled} maxLength={8000}
          className="min-w-0 focus:outline-none focus:ring-0" type="text" name="message" value={message}
          onChange={(event) => setMessage(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === "Enter" && !event.nativeEvent.isComposing && event.keyCode !== 229) {
              event.preventDefault(); void send();
            }
          }} aria-label="대화 입력" placeholder="편하게 이야기해 주세요" />
        <div className="shrink-0 flex items-center gap-3">
          <button type="button" onClick={startVoice} disabled={disabled || generating || !onVoiceTurn}
            className={`size-11 rounded-full flex items-center justify-center bg-surface text-green ${lightButtonInteraction}`}
            title={onVoiceTurn ? "실시간 음성 대화 시작" : "이 대화에서는 음성 대화를 아직 지원하지 않습니다"}
            aria-label="실시간 음성 대화 시작"><Icon name="mic" /></button>
          <button type="button" onClick={generating ? onStop : send} disabled={generating ? !onStop : disabled}
            className={`size-11 rounded-full flex items-center justify-center bg-green text-white ${greenButtonInteraction}`}
            aria-label={generating ? "답변 중단" : "메시지 보내기"} title={generating ? "답변 중단" : "메시지 보내기"}>
            {generating ? <Icon name="stop" size={16} /> : <Icon name="send" />}
          </button>
        </div>
      </>}
    </div>
    {error && <p role="alert" className="text-center text-sm text-ink">{error}</p>}
  </>;
}

function VoiceWaveform({ stream, muted }) {
  const canvasRef = useRef(null);
  useEffect(() => {
    const canvas = canvasRef.current;
    const context = canvas?.getContext("2d");
    if (!context) return;
    let audioContext, source, analyser, frame;
    const samples = new Uint8Array(512);
    const levels = new Float32Array(28);
    const color = getComputedStyle(canvas).color;
    try {
      const AudioContextClass = window.AudioContext || window.webkitAudioContext;
      if (stream && !muted && AudioContextClass) {
        audioContext = new AudioContextClass();
        source = audioContext.createMediaStreamSource(stream);
        analyser = audioContext.createAnalyser();
        analyser.fftSize = 512;
        source.connect(analyser);
        void audioContext.resume().catch(() => {});
      }
    } catch { /* Keep a quiet baseline if browser audio analysis is unavailable. */ }
    function draw() {
      const width = canvas.clientWidth;
      const height = canvas.clientHeight;
      const ratio = window.devicePixelRatio || 1;
      if (canvas.width !== Math.round(width * ratio) || canvas.height !== Math.round(height * ratio)) {
        canvas.width = Math.round(width * ratio);
        canvas.height = Math.round(height * ratio);
      }
      context.setTransform(ratio, 0, 0, ratio, 0, 0);
      context.clearRect(0, 0, width, height);
      if (analyser) analyser.getByteTimeDomainData(samples);
      const count = Math.min(28, Math.max(8, Math.floor(width / 7)));
      const step = width / count;
      context.strokeStyle = color;
      context.lineWidth = 3;
      context.lineCap = "round";
      context.globalAlpha = muted ? 0.35 : 1;
      for (let bar = 0; bar < count; bar++) {
        let sum = 0;
        const from = Math.floor(bar * samples.length / count);
        const to = Math.floor((bar + 1) * samples.length / count);
        for (let i = from; i < to; i++) sum += ((samples[i] - 128) / 128) ** 2;
        const target = analyser ? Math.min(1, Math.sqrt(sum / (to - from)) * 5) : 0;
        levels[bar] += (target - levels[bar]) * 0.35;
        const amplitude = Math.max(1, levels[bar] * (height / 2 - 3));
        const x = step * (bar + 0.5);
        context.beginPath();
        context.moveTo(x, height / 2 - amplitude);
        context.lineTo(x, height / 2 + amplitude);
        context.stroke();
      }
      frame = requestAnimationFrame(draw);
    }
    draw();
    return () => {
      cancelAnimationFrame(frame);
      source?.disconnect();
      analyser?.disconnect();
      if (audioContext) void audioContext.close().catch(() => {});
    };
  }, [stream, muted]);
  return <canvas ref={canvasRef} aria-hidden="true" className="block h-8 w-full" />;
}
