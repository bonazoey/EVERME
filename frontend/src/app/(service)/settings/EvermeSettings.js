"use client";

import Card from "@/components/Card";
import Button from "@/components/Button";
import Icon from "@/components/Icon";
import { useEffect, useRef, useState } from "react";
import api from "@/app/apis/axios";

// IDs match the built-in Realtime API voices.
const voiceGroups = [
  {
    title: "목소리",
    voices: [
      { id: "marin", name: "Marin", description: "맑고 자연스러우며 친근한 느낌의 목소리예요." },
      { id: "cedar", name: "Cedar", description: "안정감 있고 차분한 느낌의 자연스러운 목소리예요." },
      { id: "alloy", name: "Alloy", description: "균형 잡힌 중립적인 느낌의 목소리예요." },
      { id: "ash", name: "Ash", description: "낮고 침착하며 담백한 느낌의 목소리예요." },
      { id: "ballad", name: "Ballad", description: "부드럽고 표현력이 있는 감성적인 목소리예요." },
      { id: "coral", name: "Coral", description: "밝고 생기 있으며 친근한 느낌의 목소리예요." },
      { id: "echo", name: "Echo", description: "또렷하고 단단한 느낌의 목소리예요." },
      { id: "sage", name: "Sage", description: "차분하고 온화한 느낌의 목소리예요." },
      { id: "shimmer", name: "Shimmer", description: "가볍고 밝으며 선명한 느낌의 목소리예요." },
      { id: "verse", name: "Verse", description: "부드럽고 이야기하듯 전달되는 목소리예요." },
    ],
  },
];
export default function EvermeSettings({ voice, onVoiceChange, onSave, onSettingsChange, busy, settingsError }) {
  const [previewing, setPreviewing] = useState("");
  const [playing, setPlaying] = useState("");
  const [previewError, setPreviewError] = useState("");
  const audioRef = useRef(null);
  const urlRef = useRef(null);
  const abortRef = useRef(null);
  useEffect(() => () => {
    abortRef.current?.abort();
    audioRef.current?.pause();
    if (urlRef.current) URL.revokeObjectURL(urlRef.current);
  }, []);
  const preview = async (id) => {
    abortRef.current?.abort();
    audioRef.current?.pause();
    if (urlRef.current) URL.revokeObjectURL(urlRef.current);
    urlRef.current = null;
    const controller = new AbortController();
    abortRef.current = controller;
    setPreviewing(id);
    setPlaying(id);
    setPreviewError("");
    try {
      const { data } = await api.get(`/api/owner/voices/${id}/preview`, {
        responseType: "blob", timeout: 100000, signal: controller.signal,
      });
      if (controller.signal.aborted) return;
      urlRef.current = URL.createObjectURL(data);
      const audio = new Audio(urlRef.current);
      audioRef.current = audio;
      audio.onended = () => {
        if (abortRef.current === controller) { setPreviewing(""); setPlaying(""); }
      };
      audio.onerror = () => {
        if (abortRef.current === controller) {
          setPreviewError("미리듣기를 재생하지 못했습니다. 다시 시도해 주세요.");
          setPreviewing(""); setPlaying("");
        }
      };
      await audio.play();
    } catch {
      if (!controller.signal.aborted) {
        setPreviewError("미리듣기를 재생하지 못했습니다. 다시 시도해 주세요.");
        setPreviewing("");
        setPlaying("");
      }
    }
  };
  return (
    <section aria-labelledby="everme-settings" className="mt-12">
      <h2 id="everme-settings" className="mb-5 text-[22px] font-bold">
        EVERME 설정
      </h2>
      <Card>
        <h3>EVERME 음성</h3>
        {settingsError && <p role="alert" className="text-sm text-muted">{settingsError}</p>}
        {previewError && <p role="alert" className="text-sm text-muted">{previewError}</p>}
        <fieldset className="m-0 mb-6 border-0 p-0">
          <legend className="sr-only">AI 목소리 선택</legend>
          <div className="grid grid-cols-1 gap-6">
            {voiceGroups.map((group) => (
              <div key={group.title} className="min-w-0">
                <h4 className="mb-3 font-semibold text-green">
                  {group.title}
                </h4>
                <div className="grid grid-cols-2 gap-3 [@media(max-width:_760px)]:grid-cols-1">
                  {group.voices.map((option) => (
                    <div
                      key={option.id}
                      className="flex items-start gap-3 rounded-xl border border-line p-4 has-[:checked]:border-green has-[:checked]:bg-green-light"
                    >
                      <label className="flex min-w-0 flex-1 cursor-pointer items-start gap-3">
                      <input
                        type="radio"
                        name="voice"
                        value={option.id}
                        checked={voice === option.id}
                        onChange={() => {
                          onVoiceChange(option.id);
                          onSettingsChange();
                        }}
                        className="mt-1"
                      />
                      <span className="min-w-0">
                        <strong className="block">{option.name}</strong>
                        <span className="mt-1 block text-[13px] text-muted">
                          {option.description}
                        </span>
                      </span>
                      </label>
                      <button type="button" onClick={() => preview(option.id)} disabled={Boolean(previewing)}
                        aria-label={`${option.name} 목소리 ${playing === option.id ? "재생 중" : previewing === option.id ? "준비 중" : "미리듣기"}`}
                        aria-busy={previewing === option.id && playing !== option.id}
                        title={playing === option.id ? "재생 중…" : previewing === option.id ? "준비 중…" : "미리듣기"}
                        className={`flex size-10 shrink-0 items-center justify-center rounded-lg border transition-colors enabled:hover:border-green enabled:hover:bg-green enabled:hover:text-white focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-green ${playing === option.id ? "border-green bg-green text-white" : "border-line text-green disabled:opacity-50"}`}>
                        <Icon name={playing === option.id ? "play" : "speaker"} />
                      </button>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </fieldset>
        <div className="flex justify-end">
          <Button onClick={onSave} disabled={busy}>음성 설정 저장</Button>
        </div>
      </Card>

    </section>
  );
}
