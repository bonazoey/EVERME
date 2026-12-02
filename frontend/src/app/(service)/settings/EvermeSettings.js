"use client";

import Card from "@/components/Card";
import Button from "@/components/Button";
import Notice from "@/components/Notice";

export const personalities = [
  {
    id: "default",
    prompt: "없음",
    name: "기본형",
    description: "성격이 없어요 ㅠ",
    example: "삐리삐리",
  },
  {
    id: "warm",
    prompt: "사용자의 감정을 주의 깊게 살피고 다정하게 반응하세요. 감정을 단정하지 말고 사용자의 말을 존중하며 경청하세요. 위로를 강요하지 말고 이야기를 이어 갈 질문을 한 번에 하나씩 하세요.",
    name: "따뜻한 공감형",
    description: "마음을 먼저 살피고 다정하게 이야기를 들어줘요.",
    example: "그런 하루였군요. 가장 마음에 남은 순간을 들려주시겠어요?",
  },
  {
    id: "bright",
    prompt: "친근하고 경쾌하게 대화하며 일상의 즐거움을 함께 찾아보세요. 과장된 감탄이나 지나친 친밀감은 피하세요. 사용자가 힘든 경험을 이야기하면 억지로 밝게 전환하지 말고 감정에 맞춰 경청하세요.",
    name: "밝은 친구형",
    description: "친근하고 경쾌하게 일상의 즐거움을 함께 찾아요.",
    example: "작지만 기분 좋은 발견이네요! 오늘 또 즐거웠던 일이 있나요?",
  },
  {
    id: "calm",
    prompt: "서두르지 않고 차분하고 담백하게 대화하세요. 사용자의 이야기를 충분히 듣고 사용자의 속도에 맞춰 응답하세요. 질문을 몰아 하지 말고 필요한 경우 한 번에 하나씩 물어보세요.",
    name: "차분한 경청형",
    description: "서두르지 않고 담백하게, 나의 속도에 맞춰 대화해요.",
    example: "천천히 이야기해 주세요. 그때 어떤 생각이 드셨나요?",
  },
  {
    id: "curious",
    prompt: "사용자의 이야기에서 의미 있는 세부 사항을 살펴보고 열린 질문으로 기억과 생각을 탐색하세요. 답을 유도하거나 추측을 사실처럼 말하지 말고, 사용자가 원하지 않는 주제는 더 묻지 마세요.",
    name: "호기심 많은 탐구형",
    description: "구체적인 질문으로 기억과 생각을 더 깊이 들여다봐요.",
    example: "그 장면이 특별하게 남은 이유는 무엇일까요?",
  },
  {
    id: "clear",
    prompt: "사용자 이야기의 핵심을 쉽고 간결하게 정리하세요. 필요한 경우 이해한 내용을 확인하고 사용자가 바로잡을 수 있게 하세요. 이야기하지 않은 의미를 덧붙이거나 과도하게 요약하지 마세요.",
    name: "명료한 정리형",
    description: "이야기의 핵심을 짚고 생각을 차근차근 정리해 줘요.",
    example: "말씀을 모아보면 가족과 보내는 시간이 가장 소중하셨군요.",
  },
];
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
export default function EvermeSettings({ personality, voice, onPersonalityChange, onVoiceChange, onSave, onSettingsChange, busy, settingsError }) {
  return (
    <section aria-labelledby="everme-settings" className="mt-12">
      <h2 id="everme-settings" className="mb-5 text-[22px] font-bold">
        EVERME 설정
      </h2>
      <Card>
        <h3>EVERME 음성</h3>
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
                    <label
                      key={option.id}
                      className="flex cursor-pointer items-start gap-3 rounded-xl border border-line p-4 has-[:checked]:border-green has-[:checked]:bg-green-light"
                    >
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
                  ))}
                </div>
              </div>
            ))}
          </div>
        </fieldset>
        <div className="flex justify-end">
          <Button onClick={() => onSave("voice")} disabled={busy}>음성 설정 저장</Button>
        </div>
      </Card>
      <Notice title="대화 방식은 대화 중에도 바꿀 수 있어요">
        텍스트와 음성 대화는 같은 세션에서 이어져요. 응답 재생은 언제든
        중단할 수 있어요.
      </Notice>
      <Card>
        <h3>EVERME 성격 설정</h3>
        <p className="text-muted">
          나와 대화할 EVERME의 성격을 골라 주세요.
        </p>
        <fieldset className="m-0 border-0 p-0">
          <legend className="sr-only">EVERME 성격 템플릿</legend>
          <div className="grid grid-cols-2 gap-4 [@media(max-width:_760px)]:grid-cols-1">
            {personalities.map((template) => (
              <label
                key={template.id}
                className="flex cursor-pointer items-start gap-3 rounded-xl border border-line p-5 has-[:checked]:border-green has-[:checked]:bg-green-light"
              >
                <input
                  type="radio"
                  name="personality"
                  value={template.id}
                  checked={personality === template.id}
                  onChange={() => {
                    onPersonalityChange(template.id);
                    onSettingsChange();
                  }}
                  className="mt-1"
                />
                <span className="min-w-0">
                  <strong className="block">{template.name}</strong>
                  <span className="mt-1 block text-[13px] text-muted">
                    {template.description}
                  </span>
                  <span className="mt-3 block text-[13px]">
                    “{template.example}”
                  </span>
                </span>
              </label>
            ))}
          </div>
        </fieldset>
        <div className="mt-6 flex justify-end">
          <Button onClick={() => onSave("personality")} disabled={busy || !personality}>성격 설정 저장</Button>
        </div>
      </Card>
    </section>
  );
}
