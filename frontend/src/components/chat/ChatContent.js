"use client";

import { createUuid } from "@/common/uuid";
import { wordEnd } from "./ownerVoiceSession.mjs";

import { Fragment, useContext, useCallback, useEffect, useEffectEvent, useRef, useState, useSyncExternalStore } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import { correctOwnerMessage, deleteOwnerMessage, getOwnerConversation, getOwnerMessageAudio, refreshOwnerTopics, regenerateOwnerMessage, stopOwnerMessage, streamOwnerMessage } from "@/app/apis/conversationApi";
import { useRouter, useSearchParams } from "next/navigation";
import { getInitialConversations, useChatSessions } from "@/app/context/ChatSessions";
import { getOwnerPendingAnswer, getOwnerPendingVersion, setOwnerPending, subscribeOwnerPending } from "@/app/context/ownerPendingAnswers";
import {
  cloneErrorMessage,
  getAvailableClones,
} from "@/app/apis/cloneApi";
import {
  connectViewerVoiceInput,
  createViewerConversation,
  disconnectViewerVoiceInput,
  getAnswerEvidence,
  getViewerMessageAudio,
  getViewerConversation,
  getViewerPending,
  stopViewerMessage,
  streamViewerMessage,
  viewerConversationTitle,
  viewerErrorMessage,
} from "@/app/apis/viewerApi";
import ChatInput from "./ChatInput";
import { playSegmentedAudio } from "./segmentedAudioPlayback.mjs";
import { playPcmStream } from "./pcmStreamPlayback.mjs";
import EvermeMascot from "@/components/EvermeMascot";
import SelfAnalysisPanel from "./SelfAnalysisPanel";
import FloatingPanel, { useFloatingPanel } from "./FloatingPanel";
import Button from "@/components/Button";
import Badge from "@/components/Badge";
import Icon from "@/components/Icon";
import Field from "@/components/Field";
import Modal from "@/components/Modal";
const defaultQuestionSets = [
  [
    "요즘 어떤 것에 푹 빠져 있나요?",
    "자유시간이 생기면 주로 무엇을 하나요?",
    "생각만 해도 기분이 좋아지는 것이 있나요?",
  ],
  [
    "어떤 사람과 함께할 때 가장 편안한가요?",
    "사람들과의 관계에서 무엇을 중요하게 생각하나요?",
    "중요한 결정을 내릴 때 무엇을 먼저 생각하나요?",
  ],
  [
    "오늘은 어떤 하루를 보내셨나요?",
    "최근 기억에 남는 일이 있었나요?",
    "요즘 어떤 생각을 자주 하시나요?",
  ],
];

const questionDomains = [
    { domain: "emotion", label: "감정", fallback: ["요즘 가장 자주 느끼는 감정은 무엇인가요?", "기분이 가라앉을 때 어떻게 마음을 달래나요?", "최근 마음이 따뜻해진 순간은 언제였나요?"] },
    { domain: "values", label: "가치관", fallback: ["삶에서 가장 중요하게 생각하는 것은 무엇인가요?", "어떤 상황에서도 지키고 싶은 원칙이 있나요?", "스스로 잘 살고 있다고 느끼는 순간은 언제인가요?"] },
    { domain: "interests", label: "관심사", fallback: ["요즘 어떤 것에 푹 빠져 있나요?", "새롭게 배워 보고 싶은 것이 있나요?", "시간 가는 줄 모르고 즐기는 활동은 무엇인가요?"] },
    { domain: "decision", label: "의사결정", fallback: ["중요한 결정을 내릴 때 무엇을 먼저 생각하나요?", "선택이 어려울 때 누구의 조언을 구하나요?", "최근 내린 결정 중 마음에 드는 선택은 무엇인가요?"] },
    { domain: "habits", label: "습관", fallback: ["매일 빠뜨리지 않고 하는 습관이 있나요?", "하루를 시작할 때 가장 먼저 무엇을 하나요?", "새롭게 만들거나 바꾸고 싶은 습관이 있나요?"] },
    { domain: "relations", label: "대인관계", fallback: ["어떤 사람과 함께할 때 가장 편안한가요?", "가까운 사람과 의견이 다르면 어떻게 풀어 가나요?", "소중한 사람과 관계를 유지하기 위해 무엇을 하나요?"] },
    { domain: "expression", label: "표현 방식", fallback: ["내 생각이나 마음을 다른 사람에게 어떻게 표현하나요?", "고마운 마음이 들 때 어떻게 전하나요?", "말보다 글로 마음을 전하는 것이 편할 때가 있나요?"] },
];

// 새로고침 직전 질문은 제외하고 영역별 대표 질문을 고른다. 저장소에는 질문 대신 번호만 남긴다.
function pickTopicQuestions(questions) {
    return questionDomains.map((category) => {
        const recommended = [...new Set(questions.filter((question) => question.domain === category.domain).map((question) => question.text.trim()))];
        const candidates = recommended.length > 1 ? recommended : [...new Set([...recommended, ...category.fallback])];
        const key = `everme.topic-index.${category.domain}`;
        let previous = -1;
        try {
            const stored = sessionStorage.getItem(key);
            if (stored !== null) previous = Number(stored);
        } catch { /* 저장소가 차단되어도 질문 선택은 계속한다. */ }
        const indices = candidates.map((_, index) => index).filter((index) => index !== previous);
        const index = indices[Math.floor(Math.random() * indices.length)];
        try {
            sessionStorage.setItem(key, String(index));
        } catch { /* 저장소가 차단된 경우 다음 새로고침의 중복 방지만 생략한다. */ }
        return { domain: category.domain, text: candidates[index] };
    });
}

// 대변인 답변의 진행 단계(서버 status 이벤트의 steps)를 화면 문구로 바꾼다.
// active: 진행 중일 때 문구, done: 끝난 단계 이름, counted: 찾은 건수를 붙이는 검색 단계.
const viewerSteps = {
  planning: { active: "질문을 이해하고 있어요", done: "질문 이해" },
  searching: { active: "기록을 찾고 있어요", done: "기록 찾기" },
  records: { active: "기록을 찾고 있어요", done: "기록 찾기", counted: true },
  viewer_history: { active: "이전 대화를 찾아보고 있어요", done: "이전 대화 찾기", counted: true },
  memory: { active: "장기 기억을 찾아보고 있어요", done: "장기 기억 찾기", counted: true },
  reading: { active: "대화 원문을 읽고 있어요", done: "대화 원문 읽기" },
  profile: { active: "성향 분석을 확인하고 있어요", done: "성향 분석 확인" },
  thinking: { active: "답변을 생각하고 있어요", done: "생각 정리" },
  writing: { active: "답변을 쓰고 있어요", done: "답변 작성" },
  checking: { active: "근거를 확인하고 있어요", done: "근거 확인" },
  revising: { active: "근거에 맞게 답변을 다듬고 있어요", done: "답변 보완" },
  voicing: { active: "목소리를 준비하고 있어요", done: "목소리 준비" },
};

function stepInfo(stage) {
  return viewerSteps[stage] ?? { active: "답변을 준비하고 있어요", done: "답변 준비" };
}

// 걸린 시간: 10초 미만은 소수 한 자리, 그 이상은 정수 초
function formatSeconds(ms) {
  const seconds = Math.max(0, ms) / 1000;
  return `${seconds < 10 ? seconds.toFixed(1) : Math.round(seconds)}초`;
}

// 검색 단계에서 찾은 건수(0건이면 "없음"). 검색 단계가 아니거나 건수를 모르면 빈 문자열.
function stepCount(step) {
  if (!viewerSteps[step.stage]?.counted || typeof step.count !== "number") return "";
  return step.count > 0 ? `${step.count}건` : "없음";
}

// 서버가 보낸 단계 목록을 쓴다. 목록 없이 단계 이름만 오면(이전 서버) 이름이 바뀔 때마다 화면이 목록을 만든다.
function nextSteps(turn, progress) {
  if (Array.isArray(progress?.steps)) return progress.steps;
  const steps = turn.steps ?? [];
  const stage = progress?.stage;
  if (!stage || steps.at(-1)?.stage === stage) return steps;
  return [...steps, { stage, atMs: Date.now() - (turn.startedAt ?? Date.now()) }];
}

// 사용자 대화 답변과 함께 저장된 진행 요약(metadata.response.progress). 이 기능 전에 저장된 답변은 null이다.
function savedOwnerProgress(turn) {
  try {
    const progress = JSON.parse(turn.metadata ?? "null")?.response?.progress;
    return Array.isArray(progress?.steps) ? progress : null;
  } catch {
    return null;
  }
}

// 다시 열어 이어 보는 답변의 시작 시각(이 브라우저 시계 기준). 서버가 지난 시간을 주면 시계 차이 없이 맞춘다.
function pendingStartedAt(pending) {
  if (typeof pending.elapsedMs === "number") return Date.now() - pending.elapsedMs;
  return Date.parse(pending.startedAt) || Date.now();
}

function StepCheck() {
  return (
    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.4"
      strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" className="shrink-0 text-green">
      <path d="m5 12.5 4.5 4.5L19 7.5" />
    </svg>
  );
}

// 진행 중인 단계 문구 위로 밝은 빛이 왼쪽에서 오른쪽으로 지나간다(배경 위치만 움직여 가볍다). 빛이 없는 부분은 기본 회색 글씨다.
// 움직임 줄이기를 켠 사용자에게는 멈춘 회색 글씨로 보이고, 고대비 모드에서는 시스템 글자색을 쓴다.
function ShimmerText({ children }) {
  const ref = useRef(null);
  useEffect(() => {
    const preference = window.matchMedia("(prefers-reduced-motion: reduce)");
    let motion;
    function sync() {
      motion?.cancel();
      motion = preference.matches
        ? null
        : ref.current?.animate([{ backgroundPosition: "100% 0" }, { backgroundPosition: "0% 0" }], {
            duration: 2200,
            iterations: Infinity,
            easing: "linear",
          });
    }
    sync();
    preference.addEventListener("change", sync);
    return () => {
      motion?.cancel();
      preference.removeEventListener("change", sync);
    };
  }, []);
  return (
    <span
      ref={ref}
      className="bg-[linear-gradient(90deg,var(--muted)_40%,color-mix(in_srgb,var(--muted)_30%,white)_50%,var(--muted)_60%)] bg-[length:300%_100%] bg-clip-text text-transparent forced-colors:bg-none forced-colors:text-[CanvasText]"
    >
      {children}
    </span>
  );
}

// 진행 중인 단계가 시작된 뒤 지난 초(1초부터). 1초마다 이 숫자만 다시 그린다.
function ElapsedSeconds({ since }) {
  const [now, setNow] = useState(since);
  useEffect(() => {
    const tick = () => setNow(Date.now());
    tick();
    const timer = setInterval(tick, 1000);
    return () => clearInterval(timer);
  }, [since]);
  const seconds = Math.floor((now - since) / 1000);
  return seconds >= 1 ? <span className="tabular-nums text-muted">{seconds}초</span> : null;
}

// 답변을 기다리는 동안 보이는 진행 단계 목록. 끝난 단계는 체크·찾은 건수·걸린 시간과 함께 남고, 진행 중인 단계만 움직인다.
// 초안이 보이기 시작하면(compact) 진행 중인 단계 한 줄로 줄여 초안을 아래로 밀어내지 않는다.
function ViewerProgress({ steps, startedAt, compact }) {
  const list = steps?.length ? steps : [{ stage: "planning", atMs: 0 }];
  const current = list.at(-1);
  const done = compact ? [] : list.slice(0, -1);
  return (
    <div className="text-[13px] leading-[1.6]">
      {/* 화면 낭독기에는 진행 중인 단계 문구만 읽는다(초 숫자와 끝난 단계는 읽지 않는다). */}
      <p role="status" className="sr-only">{stepInfo(current.stage).active}</p>
      <ol aria-hidden="true" className="m-0 space-y-1 p-0">
        {done.map((step, index) => (
          <li key={`${step.stage}-${step.atMs}`} className="flex list-none items-center gap-2 text-muted">
            <StepCheck />
            <span>{stepInfo(step.stage).done}</span>
            <span className="tabular-nums">
              {[stepCount(step), formatSeconds(list[index + 1].atMs - step.atMs)].filter(Boolean).join(" · ")}
            </span>
          </li>
        ))}
        <li className="flex list-none items-center gap-2">
          <span className="flex size-[14px] shrink-0 items-center justify-center">
            <span className="size-1.5 rounded-full bg-green motion-safe:animate-pulse" />
          </span>
          <ShimmerText>{stepInfo(current.stage).active}</ShimmerText>
          {startedAt != null && <ElapsedSeconds since={startedAt + (current.atMs ?? 0)} />}
        </li>
      </ol>
    </div>
  );
}

// 사용자 대화의 답변 대기 표시. 서버가 보낸 진행 단계(질문 이해 → 기록 찾기 → 원문 읽기 → 생각 → 답변 작성)를
// 대변인 대화와 같은 목록으로 보여 준다. 단계를 모르는 경우(다른 방에서 돌아와 이어 보는 답변·정정·재생성)는
// "답변을 준비하고 있어요" 한 줄과 표시를 시작한 뒤 지난 초만 보여 준다.
// 음성 대화는 첫 글자가 온 뒤 첫 소리가 나기 전까지 "목소리 준비" 단계를 덧붙인다.
function OwnerProgress({ progress, voice }) {
  const [shownAt] = useState(() => Date.now());
  const startedAt = progress?.startedAt ?? voice?.startedAt ?? shownAt;
  const steps = progress?.steps?.length ? [...progress.steps] : [{ stage: progress || voice ? "planning" : "preparing", atMs: 0 }];
  if (voice?.textAt != null) {
    // 음성 대화는 글을 숨겨 두므로 "답변 작성" 대신 첫 글자부터 "목소리 준비"로 보여 준다.
    if (steps.length > 1 && steps.at(-1).stage === "writing") steps.pop();
    steps.push({ stage: "voicing", atMs: Math.max(voice.textAt - startedAt, steps.at(-1).atMs) });
  }
  return <ViewerProgress steps={steps} startedAt={startedAt} />;
}

// 확정된 답변 위에 접어 두는 진행 요약(예: "기록 3건 확인 · 6.1초"). 펼치면 단계별 찾은 건수·걸린 시간을 본다.
// 이 기능 전에 저장된 답변에는 요약이 없어 보이지 않는다.
function ProgressSummary({ progress }) {
  const steps = Array.isArray(progress?.steps) ? progress.steps : [];
  if (!steps.length || typeof progress.totalMs !== "number") return null;
  const searched = steps.filter((step) => viewerSteps[step.stage]?.counted && typeof step.count === "number");
  const found = searched.reduce((sum, step) => sum + step.count, 0);
  const title = !searched.length ? "확인 과정" : found > 0 ? `기록 ${found}건 확인` : "찾은 기록 없음";
  return (
    <details className="group text-[13px] leading-[1.6] text-muted">
      <summary className="inline-flex cursor-pointer list-none items-center gap-1 rounded-md hover:text-green focus-visible:outline-2 focus-visible:outline-green [&::-webkit-details-marker]:hidden">
        <span className="tabular-nums">{title} · {formatSeconds(progress.totalMs)}</span>
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"
          strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"
          className="transition-transform group-open:rotate-90 motion-reduce:transition-none">
          <path d="m9 6 6 6-6 6" />
        </svg>
      </summary>
      <ol className="m-0 mt-1.5 space-y-1 p-0">
        {steps.map((step, index) => {
          const end = index + 1 < steps.length ? steps[index + 1].atMs : progress.totalMs;
          return (
            <li key={`${step.stage}-${step.atMs}`} className="flex list-none items-center gap-2">
              <StepCheck />
              <span>{stepInfo(step.stage).done}</span>
              <span className="tabular-nums">
                {[stepCount(step), formatSeconds(end - step.atMs)].filter(Boolean).join(" · ")}
              </span>
            </li>
          );
        })}
      </ol>
    </details>
  );
}

// 백엔드 답변 단계(stage)를 화면 문구로 바꾼다.
const stageLabels = {
  CHAT_CONTEXT: "현재 대화",
  SUMMARY: "대화 요약",
  VIEWER_RAG: "이전 대변인 대화",
  SESSION_RAG: "기록된 대화",
  CONTEXT: "기록된 대화",
  MEMORY: "장기 기억",
  PROFILE: "분석 프로필",
  INSUFFICIENT: "근거 부족",
};

// 출처 종류마다 다른 본문 필드 중 표시할 문장을 고른다.
function sourceText(source) {
  for (const key of ["content", "summary", "text", "userText", "value"]) {
    if (typeof source[key] === "string" && source[key].trim()) return source[key];
  }
  // 분석 프로필 출처는 요소 이름과 점수로 표시한다.
  const label = source.definition?.label;
  const score = source.value?.score;
  if (label) return typeof score === "number" ? `${label} · 점수 ${Math.round(score)}` : label;
  return "원문을 표시할 수 없는 출처예요.";
}

// 출처에 표시할 본문이 있는지 확인한다(다시 연 답변은 원문 조회 전까지 본문이 없다).
function sourceHasText(source) {
  return sourceText(source) !== "원문을 표시할 수 없는 출처예요.";
}

// 출처 원문의 기록 시각을 날짜로 표시한다.
function recordedDate(value) {
  const date = value ? new Date(value) : null;
  return date && !Number.isNaN(date.getTime()) ? date.toLocaleDateString("ko-KR") : null;
}

// 대변인 답변의 문장 유형(사실·추론·안내)과 불확실성 단계·이유를 화면 문구로 바꾼다.
const claimTypes = {
  FACT: "기록된 사실",
  INFERENCE: "AI 추론",
  NOTE: "안내",
};

const claimLabelColors = {
  FACT: "bg-slate-100 text-slate-700",
  INFERENCE: "bg-[#edf2ff] text-[#3d5a94]",
  NOTE: "bg-green-light text-green",
};

const uncertaintyLevels = {
  CERTAIN: { label: "확실", tone: "" },
  MODERATE: { label: "일부 불확실", tone: "amber" },
  UNCERTAIN: { label: "불확실", tone: "amber" },
};

// 응답 근거 패널의 출처 번호(1부터)를 출처 ID로 찾는다.
function sourceNumbers(response, ids) {
  const sources = response.provenance?.sources ?? [];
  return (ids ?? [])
    .map((id) => sources.findIndex((source) => source.id === id) + 1)
    .filter((number) => number > 0);
}

// 답변 본문: 문장마다 사실·추론·안내를 구분하고 근거 출처 번호를 붙인다. 문장 정보가 없는 예전 답변은 원문만 표시한다.
// 검증 전 초안을 타자 치듯 조금씩 보여 준다. 모델은 문장을 1초 안에 다 쓰고 근거 확인에 몇 초가 더 걸려,
// 받은 대로 그리면 한꺼번에 나타나 보인다. 남은 글자가 많을수록 빠르게, 끝으로 갈수록 초당 약 30자로 그린다.
// 움직임 줄이기를 켠 사용자에게는 타자 효과 없이 받은 초안을 그대로 보여 준다.
function DraftText({ text }) {
  const [shown, setShown] = useState(0);
  const [reduceMotion] = useState(
    () => typeof window !== "undefined" && window.matchMedia("(prefers-reduced-motion: reduce)").matches,
  );
  useEffect(() => {
    if (reduceMotion || shown >= text.length) return;
    const timer = setTimeout(() => {
      setShown((count) => Math.min(text.length, count + Math.max(1, Math.ceil((text.length - count) / 40))));
    }, 30);
    return () => clearTimeout(timer);
  }, [reduceMotion, shown, text.length]);
  return <p className="whitespace-pre-wrap text-muted">{reduceMotion ? text : text.slice(0, shown)}</p>;
}

// 답변 영역 어디를 눌러도 응답 근거 창을 맨 위부터 연다(문장별로 나눠 누르지 않는다).
// 글자를 드래그해 고르는 중이면 열지 않아 답변을 복사할 수 있다. 키보드로는 답변 끝의 "응답 근거 보기" 버튼(포커스 때만 보임)을 쓴다.
// shown(0~1)을 주면 음성 대화에서 읽은 비율만큼만 글을 보인다(어절 끝까지). 다 보이기 전에는 출처 번호를 붙이지 않는다.
function AnswerText({ response, onShowSource, shown = null }) {
  const allClaims = Array.isArray(response.claims) ? response.claims : [];
  const fullText = allClaims.length ? allClaims.map((claim) => claim.text ?? "").join(" ") : response.answer ?? "";
  const limit = shown == null ? Infinity : wordEnd(fullText, Math.round(fullText.length * Math.min(1, Math.max(0, shown))), fullText.length);
  // 보일 만큼 자른 문장. 아직 읽지 않은 문장은 뺀다(원래 순번 index는 유지한다).
  const claims = [];
  let offset = 0;
  allClaims.forEach((claim, index) => {
    const text = claim.text ?? "";
    const visible = Math.max(0, Math.min(text.length, limit - offset));
    if (visible > 0) claims.push({ ...claim, text: text.slice(0, visible), partial: visible < text.length, index });
    offset += text.length + 1;
  });
  function open() {
    if (window.getSelection()?.toString()) return;
    onShowSource(null);
  }
  // 연속된 유형만 묶는다. 출처 번호는 근거 창에서 쓰는 원래 문장 순번을 유지한다.
  const paragraphs = [];
  claims.forEach((claim) => {
    const index = claim.index;
    if (!paragraphs.length || paragraphs.at(-1).type !== claim.type) {
      paragraphs.push({ type: claim.type, start: index, sentences: [] });
    }
    paragraphs.at(-1).sentences.push({ claim, index });
  });
  return (
    // 호버 음영은 질문 말풍선과 같은 둥글기·안쪽 여백(rounded-[18px] px-4 py-2)이고, 같은 만큼 바깥 여백을 빼 글자 위치는 그대로다.
    <div onClick={open} className="-mx-4 -my-2 cursor-pointer rounded-[18px] px-4 py-2 hover:bg-slate-100">
      {!allClaims.length ? (
        <p className="m-0 whitespace-pre-wrap [overflow-wrap:anywhere] text-ink">{fullText.slice(0, limit)}</p>
      ) : (
        <dl className="m-0 grid grid-cols-[max-content_minmax(0,1fr)] items-baseline gap-x-3 gap-y-4 text-ink">
          {paragraphs.map(({ type, start, sentences }) => (
            <Fragment key={start}>
              <dt className={`justify-self-start whitespace-nowrap rounded px-1.5 py-0.5 text-xs font-semibold ${claimLabelColors[type] ?? ""}`}>
                {claimTypes[type] ?? type}
              </dt>
              <dd className="m-0 min-w-0 whitespace-pre-wrap [overflow-wrap:anywhere]">
                {sentences.map(({ claim, index }, offset) => {
                  const numbers = sourceNumbers(response, claim.evidenceIds);
                  return (
                    <Fragment key={index}>
                      {offset > 0 && " "}
                      {claim.text}
                      {type !== "NOTE" && !claim.partial && numbers.length > 0 && (
                        <sup className="ml-0.5 text-xs text-green">[{numbers.join(",")}]</sup>
                      )}
                    </Fragment>
                  );
                })}
              </dd>
            </Fragment>
          ))}
        </dl>
      )}
      <button type="button" aria-controls="answer-evidence"
        onClick={(event) => { event.stopPropagation(); onShowSource(null); }}
        className="sr-only cursor-pointer text-sm text-green focus-visible:not-sr-only focus-visible:mt-2 focus-visible:inline-block focus-visible:rounded focus-visible:outline-2 focus-visible:outline-green">
        응답 근거 보기
      </button>
    </div>
  );
}

// 대화 이력의 질문·응답 쌍을 화면 대화 형식으로 바꾼다.
// 대변인 답변이 도착하면 화면 낭독기에 읽어 줄 한 줄: 도착 · AI 추론 문장 수.
// 확실·불확실 같은 답변 라벨은 화면에서 뺐으므로 읽어 주지 않는다(판정과 함께 응답 근거 창에서 본다).
function answerNoticeOf(response) {
  const parts = ["답변이 도착했어요"];
  const inferred = (response.claims ?? []).filter((claim) => claim.type === "INFERENCE").length;
  if (inferred) parts.push(`AI 추론 ${inferred}문장`);
  return parts.join(" · ");
}

function toViewerTurns(history) {
  return (history?.messages ?? []).map((item) => ({
    user: item.question,
    // 다시 연 답변에는 출처 원문이 없으므로 근거 패널이 messageId로 원문을 다시 조회한다.
    response: item.response ? { ...item.response, messageId: item.messageId } : null,
  }));
}

// 새 대화에서 첫 발언으로 대화방이 만들어지면 주소만 바꾸고(replaceState) 화면은 그대로 둔다.
// 그 뒤 주소가 이 대화방이 아닌 곳(예: 로고·AI 대화 메뉴의 /owner/chat)으로 바뀌면 새 화면으로 다시 만든다.
// 첫 답변이 취소·실패해 대화방이 지워지면 감시를 먼저 풀고 주소를 되돌려, 입력·오류 문구가 남은 지금 화면을 유지한다.
export default function ChatContent(props) {
  const urlConversation = useSearchParams().get("conversation");
  const [created, setCreated] = useState(null);
  const [generation, setGeneration] = useState(0);
  // 주소 갱신이 한 박자 늦게 반영될 수 있어, 바뀐 주소를 한 번 확인한 뒤부터 벗어남을 감시한다.
  if (created && !created.seen && urlConversation === created.id) {
    setCreated({ ...created, seen: true });
  } else if (created?.seen && urlConversation !== created.id) {
    setCreated(null);
    setGeneration((value) => value + 1);
  }
  return <ChatView key={generation} {...props} onConversationCreated={(id) => setCreated({ id, seen: false })}
    onConversationDiscarded={() => setCreated(null)} />;
}

function ChatView({
  viewer = false,
  conversationId,
  initialEmpty = false,
  owner = "김영희",
  ownerEmail: requestedOwnerEmail,
  level: ownerLevel = "L2 개인",
  onConversationCreated,
  onConversationDiscarded,
}) {
  const base = viewer ? "/viewer/chat" : "/owner/chat";
  const router = useRouter();
  const { jwt, authRevision } = useContext(AuthContext);
  const authenticated = Boolean(jwt);
  const currentToken = useEffectEvent(() => jwt);
  const [sending, setSending] = useState(false);
  // 음성 대화의 마지막 답변을 음성 구간에 맞춰 보여 줄 글자 수. null이면 숨기지 않는다.
  const [voiceReveal, setVoiceReveal] = useState(null);
  // 보내는 중인 답변의 진행 단계: { startedAt, steps }. 서버 status 이벤트로 단계가 바뀐다.
  const [ownerProgress, setOwnerProgress] = useState(null);
  const [voiceActive, setVoiceActive] = useState(false);
  const [loading, setLoading] = useState(!viewer && /^\d+$/.test(conversationId ?? ""));
  const [error, setError] = useState("");
  const requestRef = useRef(false);
  const streamRef = useRef(null);
  // 다른 대화방으로 이동해 화면이 사라져도 진행 중인 답변은 서버에서 끝까지 생성·저장한다.
  // 이 효과를 아래 효과보다 먼저 선언해, 화면 해제 시 mountedRef가 먼저 false가 되게 한다.
  const mountedRef = useRef(true);
  useEffect(() => {
    mountedRef.current = true;
    return () => { mountedRef.current = false; };
  }, []);
  // 로그인 계정이 바뀌면 이전 계정의 답변 생성은 중지한다. 화면 해제(대화방 이동)는 중지하지 않는다.
  useEffect(() => () => {
    const active = streamRef.current;
    if (!active || !mountedRef.current) return;
    active.controller.abort();
    void stopOwnerMessage(currentToken(), active.requestId).catch(() => {});
  }, [authenticated, authRevision]);
  const audioRef = useRef(null);
  const [audioMessageId, setAudioMessageId] = useState(null);
  const sessionIdRef = useRef(null);
  useEffect(() => () => {
    const active = audioRef.current;
    if (active) {
      active.controller.abort();
      void active.context?.close().catch(() => {});
    }
  }, []);
  const serverConversation = !viewer && /^\d+$/.test(conversationId ?? "");
  // 이 대화방에서 다른 화면이 보낸 답변이 아직 작성 중이면 그 내용을 받는다. 끝나면 version이 올라 대화를 다시 불러온다.
  const pendingId = serverConversation ? conversationId : null;
  const pendingAnswer = useSyncExternalStore(subscribeOwnerPending,
    () => getOwnerPendingAnswer(pendingId), () => null);
  const pendingVersion = useSyncExternalStore(subscribeOwnerPending,
    () => getOwnerPendingVersion(pendingId), () => 0);
  const mode = viewer ? "viewer" : "user";
  const { conversations, completeConversation, deleteConversation } = useChatSessions();
  const conversation = (
    conversations[mode] ?? getInitialConversations(mode)
  ).find((item) => item.id === conversationId);
  const [modal, setModal] = useState(null);
  const [message, setMessage] = useState(conversation?.message ?? "");
  const [correction, setCorrection] = useState("");
  const [correctingTurn, setCorrectingTurn] = useState(0);
  const [sentTurns, setSentTurns] = useState([]);
  const [suggestedQuestions, setSuggestedQuestions] = useState([]);
  const [topicsLoading, setTopicsLoading] = useState(true);
  const [topicsError, setTopicsError] = useState(false);
  const [topicsRetry, setTopicsRetry] = useState(0);
  const [selectedQuestion, setSelectedQuestion] = useState(null);
    const [questionSkipped, setQuestionSkipped] = useState(true);
    const [openingQuestion, setOpeningQuestion] = useState(null);
  const [featuredDomain, setFeaturedDomain] = useState("emotion");
  const [editing, setEditing] = useState(false);
  const [regeneratingTurn, setRegeneratingTurn] = useState(null);
  const [answerFeedback, setAnswerFeedback] = useState({});
  const backendConversation = /^\d+$/.test(conversationId ?? "")
    ? conversationId
    : null;
  // 대화 상대 클론: 새 대화는 ?owner=, 기존 대화는 서버가 확인한 대화의 소유자 이메일을 쓴다.
  const [detailOwnerEmail, setDetailOwnerEmail] = useState(null);
  const ownerEmail = requestedOwnerEmail || detailOwnerEmail;
  const [clone, setClone] = useState(null);
  const [cloneError, setCloneError] = useState("");
  const ownerName = viewer ? (clone?.ownerName ?? "…") : owner;
  // 접근 등급은 정보이용자에게 보여 주지 않는다(대화 헤더·응답 근거 배지 모두). 등급 적용은 서버가 한다.
  const level = viewer ? "" : ownerLevel;
  const viewerBlocked = !viewer
    ? ""
    : !ownerEmail && !backendConversation
      ? "대화할 AI 클론을 먼저 선택해 주세요."
      : cloneError;

  useEffect(() => {
    if (!viewer || !ownerEmail) return;
    let cancelled = false;
    getAvailableClones()
      .then(({ data }) => {
        if (cancelled) return;
        const found = data.items.find(
          (item) => item.ownerEmail.toLowerCase() === ownerEmail.toLowerCase(),
        );
        if (found) setClone(found);
        else setCloneError("이용 권한이 없는 클론이에요. 초대를 수락한 클론만 대화할 수 있어요.");
      })
      .catch((error) => {
        if (!cancelled) setCloneError(cloneErrorMessage(error));
      });
    return () => {
      cancelled = true;
    };
  }, [viewer, ownerEmail]);
  const [viewerSessionId, setViewerSessionId] = useState(backendConversation);
  const [viewerTurns, setViewerTurns] = useState([]);
  // 답변 도착 알림(화면 낭독기용). 같은 문장이 이어져도 다시 읽히도록 비웠다가 채운다.
  const [answerNotice, setAnswerNotice] = useState("");
  function announceAnswer(response) {
    setAnswerNotice("");
    window.setTimeout(() => setAnswerNotice(answerNoticeOf(response)), 100);
  }
  const [viewerLoading, setViewerLoading] = useState(
    viewer && Boolean(backendConversation),
  );
  const [viewerLoadError, setViewerLoadError] = useState("");
  // 지금 등급보다 높은 등급으로 받은 답변이 있는 이전 대화는 읽기만 할 수 있다(서버가 continuable=false로 알려 줌).
  const [viewerContinuable, setViewerContinuable] = useState(true);
  // 응답 근거 창의 접힘 상태(사용자 대화 "자기 분석 현황" 창과 같은 FloatingPanel 공통 규칙).
  const evidencePanel = useFloatingPanel("everme.evidenceCollapsed");
  const evidenceCollapsed = evidencePanel.collapsed;
  const setEvidenceCollapsed = evidencePanel.setCollapsed;
  const [evidenceTurn, setEvidenceTurn] = useState(null);
  // 지워지는 턴(중지·다시 묻기)의 응답 근거 창을 닫을 때 그 턴의 위치를 찾으려고 최신 대화 턴을 둔다.
  const viewerTurnsRef = useRef(viewerTurns);
  useEffect(() => {
    viewerTurnsRef.current = viewerTurns;
  }, [viewerTurns]);
  // 근거 확인 중에 열어 둔 창의 답변이 지워지면 창을 닫는다(같은 자리에 오는 다음 답변에서 창이 저절로 열리지 않게).
  function closeEvidenceOfTurn(key) {
    const index = viewerTurnsRef.current.findIndex((turn) => turn.key === key);
    if (index >= 0) setEvidenceTurn((current) => (current === index ? null : current));
  }
  // 답변의 출처 번호로 패널을 열 때 이동할 문장 순번. 같은 번호를 다시 눌러도 이동하도록 누른 시각을 함께 둔다.
  const [evidenceTarget, setEvidenceTarget] = useState(null);
  // 권한이 없어진 것을 확인한 시각. 있으면 오류가 아니라 보호 조치로 안내한다.
  const [revokedAt, setRevokedAt] = useState(null);
  // 대화 중 권한이 철회·만료되면(403) 대화 내용과 입력창을 숨기고 이용 가능 클론으로 안내한다.
  function blockIfRevoked(error) {
    if (error?.response?.status !== 403) return;
    setEvidenceTurn(null);
    setRevokedAt(new Date());
    setCloneError("이 클론을 이용할 권한이 없어졌어요. 초대한 분이 권한을 거두었을 수 있어요.");
  }
  const empty = viewer
    ? !viewerBlocked &&
      viewerTurns.length === 0 &&
      !viewerLoading &&
      !viewerLoadError
    : !message && !sentTurns.length && !serverConversation;

  // 다른 대화를 보는 동안에도 서버는 답변을 계속 만든다. 돌아왔을 때 아직 만들고 있으면 "생성 중" 턴을 붙이고,
  // 끝날 때까지 진행 상태를 확인하다가 끝나면 저장된 대화 이력을 다시 불러온다.
  const resumedRequestRef = useRef(null);
  useEffect(() => {
    if (!viewer || !backendConversation) return;
    let cancelled = false;
    let timer = null;
    const pendingTurn = (pending) => ({
      key: pending.requestId, user: pending.question, pending: true, status: pending.stage, draft: pending.draft,
      steps: pending.steps ?? [], startedAt: pendingStartedAt(pending),
    });
    const reload = () => getViewerConversation(backendConversation).then(({ data }) => {
      if (cancelled) return;
      resumedRequestRef.current = null;
      setViewerTurns(toViewerTurns(data));
    });
    const watch = () => {
      timer = setTimeout(() => {
        getViewerPending(backendConversation)
          .then(({ data }) => {
            if (cancelled) return;
            if (data.pending) {
              resumedRequestRef.current = data.requestId;
              updateViewerTurn(data.requestId, (turn) => ({ status: data.stage, draft: data.draft, steps: nextSteps(turn, data) }));
              watch();
            } else {
              void reload().catch(() => {});
            }
          })
          .catch(() => {
            if (!cancelled) watch();
          });
      }, 1000);
    };
    // 진행 중 여부를 이력보다 먼저 확인한다. 그 사이 답변이 끝나 이력에 들어가도 다음 확인에서 이력을 다시 불러와 맞춘다.
    const pendingRequest = getViewerPending(backendConversation)
      .then(({ data }) => data)
      .catch(() => ({ pending: false }));
    getViewerConversation(backendConversation)
      .then(async ({ data }) => {
        const pending = await pendingRequest;
        if (cancelled) return;
        const loaded = toViewerTurns(data);
        if (pending.pending) {
          resumedRequestRef.current = pending.requestId;
          setViewerTurns([...loaded, pendingTurn(pending)]);
          watch();
        } else {
          setViewerTurns(loaded);
        }
        setViewerContinuable(data.continuable !== false);
        if (data.ownerEmail) {
          setDetailOwnerEmail(data.ownerEmail);
          // 주소에 대화 상대를 남겨 사이드바의 새 대화(+)가 같은 클론으로 열리게 한다.
          const params = new URLSearchParams(window.location.search);
          if (!params.get("owner")) {
            params.set("owner", data.ownerEmail);
            window.history.replaceState(null, "", `${window.location.pathname}?${params}`);
          }
        }
      })
      .catch((error) => {
        if (cancelled) return;
        blockIfRevoked(error);
        setViewerLoadError(viewerErrorMessage(error));
      })
      .finally(() => {
        if (!cancelled) setViewerLoading(false);
      });
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [viewer, backendConversation]);
  const messageListRef = useRef(null);
  const [showJump, setShowJump] = useState(false);
  const sentCount = viewer ? viewerTurns.length : sentTurns.length;
  const updateScrollPosition = useCallback((list) => {
    setShowJump(list.scrollHeight - list.clientHeight - list.scrollTop > 4);
  }, []);

  useEffect(() => {
    const list = messageListRef.current;
    if (!empty && list) list.scrollTop = list.scrollHeight;
  }, [conversationId, empty, sentCount]);

  useEffect(() => {
    const list = messageListRef.current;
    if (empty || !list) return;
    const observer = new ResizeObserver(() => updateScrollPosition(list));
    observer.observe(list);
    if (list.firstElementChild) observer.observe(list.firstElementChild);
    return () => observer.disconnect();
  }, [empty, updateScrollPosition]);

  function jumpToLatest() {
    const list = messageListRef.current;
    if (!list) return;
    list.focus({ preventScroll: true });
    list.scrollTop = list.scrollHeight;
    updateScrollPosition(list);
  }
  const closeModal = useCallback(() => setModal(null), [setModal]);
  const closeCorrectionModal = useCallback(() => {
    if (!editing) closeModal();
  }, [editing, closeModal]);
  // 다른 화면이 보낸 답변이 작성 중이면 마지막 턴으로 붙여 보여 주고, 끝날 때까지 새 전송·정정을 막는다.
  const resumedAnswer = !viewer && !sending ? pendingAnswer : null;
  const ownerBusy = sending || Boolean(resumedAnswer);
  const turns = viewer ? viewerTurns : resumedAnswer ? [...sentTurns, resumedAnswer] : sentTurns;
  // 음성 대화에서 아직 음성으로 다 읽지 않은 마지막 답변의 위치와 지금 보여 줄 글
  const voiceHiddenIndex = !viewer && voiceReveal ? turns.length - 1 : -1;
  const visibleAssistant = (turn, index) =>
    index === voiceHiddenIndex ? (turn.assistant ?? "").slice(0, voiceReveal.shown) : turn.assistant;
  // 음성이 재생을 시작한 구간 끝(end)까지 답변을 보여 준다. end가 null이면 숨김을 풀어 전부 보여 준다.
  // 대변인 음성 대화: 답변 음성이 재생되기 시작하거나 끊기면 숨겨 둔 답변을 모두 보여 준다(근거 표시 때문에 나눠 보여 주지 않는다).
  // 음성 대화의 마지막 답변 글을 읽을 글(speech) end 위치까지 드러낸다. end가 없으면(재생 끝·끊김) 전부 보인다.
  // 저장 전에 첫 구간 음성이 먼저 나오기 시작하면(아직 pending) 위치만 기록해 두고, 답변이 오면 그 위치부터 보인다.
  function revealViewerVoiceAnswer(end) {
    setViewerTurns((previous) => {
      const index = previous.findLastIndex((turn) => turn.voice);
      if (index < 0) return previous;
      const turn = previous[index];
      const voiceShown = end == null ? null : Math.max(turn.voiceShown ?? 0, end);
      if (turn.voicingAt == null && turn.voiceShown === voiceShown && (!turn.pending || turn.voiceRevealed)) return previous;
      const next = { ...turn, voicingAt: null, voiceShown, steps: turn.pending ? turn.steps : null,
        voiceRevealed: turn.pending || turn.voiceRevealed };
      return previous.map((item, position) => (position === index ? next : item));
    });
  }
  function revealVoiceAnswer(end) {
    setVoiceReveal((current) => (current && end != null ? { ...current, shown: Math.max(current.shown, end) } : null));
  }
  // 첫 답변을 작성 중인 새 대화방으로 돌아오면 아직 저장 전인 추천 질문을 공유받은 값으로 보여 준다.
  const shownOpeningQuestion = openingQuestion ?? (sentTurns.length === 0 ? resumedAnswer?.openingQuestion ?? null : null);
  // 대변인 질문은 스트림으로 보낸다. 음성 세션은 시작할 때 받은 함수를 계속 쓰므로,
  // 대화 ID·진행 중 요청·대화 상대는 렌더링 시점 값이 아니라 ref로 읽고 대화 턴은 요청 ID(key)로 갱신한다.
  const viewerSessionIdRef = useRef(backendConversation);
  const viewerStreamRef = useRef(null);
  const viewerTargetRef = useRef({ ownerEmail, clone });
  useEffect(() => {
    viewerTargetRef.current = { ownerEmail, clone };
  }, [ownerEmail, clone]);
  // 화면을 떠날 때는 스트림 구독만 끊는다. 서버는 답변을 끝까지 만들어 저장하고, 돌아오면 진행 상태·이력으로 다시 보여 준다.
  useEffect(() => () => {
    viewerStreamRef.current?.controller.abort();
  }, []);
  const latestEvidence = viewerTurns.findLastIndex((turn) => !turn.response?.hidden && (turn.response || turn.pending));
  const selectedIndex = evidenceTurn != null && viewerTurns[evidenceTurn]?.response && !viewerTurns[evidenceTurn].response.hidden
    ? evidenceTurn : latestEvidence;
  const selectedTurn = viewerTurns[selectedIndex];
  // 접혔을 때 머리에 보일 요약: 고른 답변의 종합 신뢰성 단계(판정 전이면 없음).
  const selectedReliability = selectedTurn?.response ? reliabilityOf(selectedTurn.response) : null;
  const evidenceSummary = selectedReliability === null ? null
    : `신뢰성 ${matchLevels.find((item) => selectedReliability >= item.min).label}`;
  const viewerPending = viewerTurns.some((turn) => turn.pending);
  // 대변인 음성 대화: 듣기·전사 연결은 대화할 클론의 이용 권한을 확인한 뒤 열고, 답변 음성은 검증된 대변인 답변을 소유자 목소리로 읽는다.
  const viewerVoiceApi = {
    connect: (token, sdp) => connectViewerVoiceInput(token, viewerTargetRef.current.ownerEmail, sdp),
    disconnect: disconnectViewerVoiceInput,
    audio: getViewerMessageAudio,
  };
  // values는 바꿀 값이나, 지금 턴을 받아 바꿀 값을 돌려주는 함수다.
  function updateViewerTurn(key, values) {
    setViewerTurns((previous) =>
      previous.map((turn) =>
        turn.key === key ? { ...turn, ...(typeof values === "function" ? values(turn) : values) } : turn,
      ),
    );
  }
  // 질문을 보내고 검증·저장된 답변을 기다린다. 음성 턴이면 답변 음성을 요청할 대화·답변 ID를 돌려준다.
  // 중지(끼어들기)하면 서버가 저장 전에 멈추므로 화면에서도 그 질문을 지운다.
  // onAudio(audio): 음성 턴에서 답변 확정 즉시 서버가 보내기 시작한 첫 구간 음성 조각 스트림을 넘긴다.
  async function sendViewer(text, { voice = false, onAudio } = {}) {
    if (viewerStreamRef.current) return null;
    const requestId = crypto.randomUUID();
    const active = { controller: new AbortController(), requestId };
    viewerStreamRef.current = active;
    setEvidenceTurn(null);
    setEvidenceTarget(null);
    setViewerTurns((previous) => [...previous, { key: requestId, user: text, pending: true, voice, startedAt: Date.now(), steps: [] }]);
    try {
      const target = viewerTargetRef.current;
      if (!target.ownerEmail || !target.clone) throw new Error("대화할 AI 클론을 확인하지 못했어요.");
      let sessionId = viewerSessionIdRef.current;
      if (!sessionId) {
        const { data } = await createViewerConversation(target.ownerEmail);
        sessionId = data.sessionId;
        viewerSessionIdRef.current = sessionId;
        setViewerSessionId(sessionId);
        completeConversation(mode, text, sessionId, base, viewerConversationTitle(target.clone.ownerName, text), {
            ownerName: target.clone.ownerName,
            rawTitle: text,
        });
        // 페이지를 다시 마운트하지 않고 주소에만 대화 ID를 남겨 응답 대기 상태를 유지한다.
        const params = new URLSearchParams(window.location.search);
        params.set("conversation", sessionId);
        window.history.replaceState(null, "", `${base}?${params}`);
      }
      const data = await streamViewerMessage(jwt, sessionId, text, requestId, active.controller.signal,
        (progress) => updateViewerTurn(requestId, (turn) => ({ status: progress?.stage ?? turn.status, steps: nextSteps(turn, progress) })),
        (draft) => updateViewerTurn(requestId, { draft }),
        // 답변 뒤에 끝나는 신뢰성 판정을 같은 턴의 답변에 채운다(근거 패널이 열려 있으면 바로 바뀐다).
        // 판정이 평가용 원문으로 출처를 넓혔으면 provenance도 함께 온다.
        ({ messageId, reliability, provenance }) =>
          setViewerTurns((previous) =>
            previous.map((turn) =>
              turn.key === requestId && turn.response && String(turn.response.messageId) === String(messageId)
                ? { ...turn, response: { ...turn.response, reliability, ...(provenance ? { provenance } : {}) } }
                : turn,
            ),
          ),
        { voice, onAudio: (audio) => { if (!active.controller.signal.aborted) onAudio?.(audio); } });
      if (!data) {
        closeEvidenceOfTurn(requestId);
        setViewerTurns((previous) => previous.filter((turn) => turn.key !== requestId));
        return null;
      }
      // 음성 대화는 답변 음성이 나오기 시작할 때까지 진행 표시에 "목소리 준비" 단계를 이어 보여 주고 답변 글은 숨긴다.
      // 서버가 "목소리 준비" 단계를 보냈으면 그 시각을 쓴다. 저장 전에 이미 음성이 나오기 시작했으면(voiceRevealed) 바로 글을 보인다.
      updateViewerTurn(requestId, (turn) => {
        const waiting = voice && !turn.voiceRevealed;
        const sent = turn.steps?.find((step) => step.stage === "voicing");
        return { pending: false, status: null, draft: null, response: data, steps: waiting ? turn.steps : null,
          voicingAt: waiting ? sent?.atMs ?? Date.now() - (turn.startedAt ?? Date.now()) : null,
          speechLength: data.initialAudio?.speech?.length ?? null };
      });
      announceAnswer(data);
      // 대화가 3쌍이 되어 서버가 제목을 새로 만들었으면 사이드바 제목을 바꾼다.
      if (data.title) {
        completeConversation(mode, text, sessionId, base, viewerConversationTitle(target.clone.ownerName, data.title), {
            ownerName: target.clone.ownerName,
            rawTitle: data.title,
        });
      }
      // 음성 세션의 구간 끝 위치는 읽을 글(speech) 기준이라 그 글을 함께 넘긴다.
      return voice ? { text: data.initialAudio?.speech || data.answer, conversationId: sessionId, messageId: data.messageId,
        initialAudio: data.initialAudio } : data;
    } catch (error) {
      blockIfRevoked(error);
      const message = error.response || error.request
        ? viewerErrorMessage(error)
        : error.message;
      // 검증 전 초안이 보였다면 지운 이유를 함께 알린다(확인되지 않은 내용은 남기지 않는다).
      setViewerTurns((previous) =>
        previous.map((turn) =>
          turn.key === requestId
            ? { ...turn, pending: false, status: null, draftDiscarded: Boolean(turn.draft), draft: null, error: message }
            : turn,
        ),
      );
      return null;
    } finally {
      if (viewerStreamRef.current === active) viewerStreamRef.current = null;
    }
  }
  // 실패한 마지막 질문을 같은 문장으로 다시 보낸다. 실패한 턴은 지우고 새 턴으로 다시 시작한다.
  function retryViewer(turn) {
    if (viewerStreamRef.current || !turn.user) return;
    closeEvidenceOfTurn(turn.key);
    setViewerTurns((previous) => previous.filter((item) => item.key !== turn.key));
    void sendViewer(turn.user);
  }
  // 진행 중인 대변인 질문을 멈춘다(중지 버튼·음성 끼어들기). 서버가 저장을 시작하기 전이면 질문·답변이 저장되지 않는다.
  function stopViewerResponse() {
    const active = viewerStreamRef.current;
    // 다른 대화를 보다 돌아와 이어 보는 답변이면 서버에 중지만 알리고 "생성 중" 턴을 지운다(저장을 시작했으면 다음 확인 때 이력에 나타난다).
    if (!active && resumedRequestRef.current) {
      const requestId = resumedRequestRef.current;
      resumedRequestRef.current = null;
      closeEvidenceOfTurn(requestId);
      setViewerTurns((previous) => previous.filter((turn) => turn.key !== requestId));
      void stopViewerMessage(jwt, requestId).catch(() => {});
      return;
    }
    if (!active) return;
    viewerStreamRef.current = null;
    active.controller.abort();
    void stopViewerMessage(jwt, active.requestId).catch(() => {});
  }
  useEffect(() => {
    if (!serverConversation || !authenticated) return;
    const controller = new AbortController();
    getOwnerConversation(currentToken(), conversationId, controller.signal)
      .then(({ data }) => {
        setSentTurns(data.turns.map((turn) => ({
          id: turn.id, user: turn.user_text, assistant: turn.assistant_text, progress: savedOwnerProgress(turn),
        })));
        setOpeningQuestion(data.openingQuestion ?? null);
        completeConversation(mode, data.turns[0]?.user_text ?? "", String(data.id), base, data.topic);
      })
      .catch((failure) => {
        if (!controller.signal.aborted) setError(failure.response?.data?.message ?? "대화를 불러오지 못했습니다. 새로고침해 주세요.");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [serverConversation, conversationId, authenticated, authRevision, completeConversation, mode, base, pendingVersion]);

  useEffect(() => {
    if (viewer || serverConversation || !authenticated) return;
    const controller = new AbortController();
    Promise.resolve().then(() => {
      if (controller.signal.aborted) return;
      setTopicsLoading(true);
      setTopicsError(false);
      setSuggestedQuestions([]);
      setSelectedQuestion(null);
    });
    refreshOwnerTopics(currentToken())
      .then((questions) => {
        if (controller.signal.aborted) return;
        const picked = pickTopicQuestions(questions);
        setSuggestedQuestions(picked);
        const pick = picked[0];
        setFeaturedDomain(pick.domain);
        setSelectedQuestion(null);
        setTopicsError(false);
      })
      .catch(() => { if (!controller.signal.aborted) setTopicsError(true); })
      .finally(() => { if (!controller.signal.aborted) setTopicsLoading(false); });
    return () => controller.abort();
  }, [viewer, serverConversation, authenticated, authRevision, topicsRetry]);

  // onAudio(payload): 음성 턴에서 저장 전에 준비된 첫 구간 음성을 그 구간의 글과 함께 넘긴다.
  async function send(text, { voice = false, onAudio } = {}) {
    if (viewer) {
      // 음성 턴은 답변 음성을 요청해야 해서 끝까지 기다린다. 글 입력은 바로 입력창을 비운다.
      if (voice) return sendViewer(text, { voice: true, onAudio });
      void sendViewer(text);
      return true;
    }
    if (editing) return false;
    if (requestRef.current || loading || resumedAnswer) return false;
    if (!viewer) {
      if (!jwt) {
        setError("로그인 후 대화를 시작해 주세요.");
        return false;
      }
      requestRef.current = true;
      const controller = new AbortController();
      const requestId = createUuid();
      streamRef.current = { controller, requestId };
      setSending(true);
      // 음성 턴은 답변 글을 숨겨 두었다가 음성이 재생되는 구간까지만 보여 준다.
      // startedAt·textAt은 대기 표시의 단계(생각 → 목소리 준비)와 걸린 시간에 쓴다.
      const startedAt = Date.now();
      setVoiceReveal(voice ? { shown: 0, startedAt, textAt: null } : null);
      setOwnerProgress({ startedAt, steps: null });
      setError("");
      // 작성 중인 답변을 대화방 ID로 공유해, 다른 방에 갔다가 돌아온 화면과 사이드바("답변 중")에서도 보이게 한다.
      // 새 대화는 서버가 첫 발언으로 대화방을 만들면(session 이벤트) 그 ID로 공유를 시작하고 사이드바·주소에 바로 반영한다.
      const existingRoom = sessionIdRef.current ?? (serverConversation ? conversationId : null);
      const firstQuestion = sentTurns.length === 0 ? selectedQuestion : null;
      let pendingKey = existingRoom;
      let createdRoom = null;
      let streamed = "";
      // 다른 방에 갔다가 돌아온 화면도 같은 진행 단계를 보도록 공유한다.
      let progress = { startedAt, steps: null };
      const sharePending = () => {
        if (pendingKey) setOwnerPending(pendingKey, { user: text, assistant: streamed, requestId, openingQuestion: firstQuestion, progress });
      };
      // 첫 답변이 취소·실패하면 서버가 미리 만든 대화방을 지운다. 이 화면의 주소는 바로 되돌리고,
      // 사이드바는 서버에서 실제로 지워졌는지(저장된 발언이 없는지) 확인한 뒤 뺀다.
      const discardCreatedRoom = () => {
        if (!createdRoom) return;
        const room = createdRoom;
        createdRoom = null;
        if (sessionIdRef.current === room) sessionIdRef.current = null;
        if (mountedRef.current && !voice) {
          onConversationDiscarded();
          window.history.replaceState(null, "", base);
        }
        getOwnerConversation(jwt, room)
          .then(({ data }) => (data.turns.length ? completeConversation(mode, text, room, base, data.topic) : Promise.reject()))
          .catch(() => {
            deleteConversation(mode, room);
            // 다른 화면에서 그 대화방을 보고 있으면 새 대화 화면으로 옮긴다.
            if (!mountedRef.current && new URLSearchParams(window.location.search).get("conversation") === room) router.replace(base);
          });
      };
      sharePending();
      try {
        setMessage(text);
        if (sentTurns.length === 0) setOpeningQuestion(selectedQuestion);
        setSentTurns((previous) => [...previous, { user: text, assistant: "" }]);
        const data = await streamOwnerMessage(jwt, existingRoom, text,
          selectedQuestion, requestId, controller.signal,
          (delta) => {
            if (controller.signal.aborted) return;
            if (voice && !streamed) {
              const textAt = Date.now();
              setVoiceReveal((current) => (current && current.textAt == null ? { ...current, textAt } : current));
            }
            streamed += delta;
            sharePending();
            setSentTurns((previous) => previous.map((turn, index) =>
              index === previous.length - 1 ? { ...turn, assistant: turn.assistant + delta } : turn));
          }, voice,
          (room) => {
            createdRoom = String(room.id);
            pendingKey = createdRoom;
            sharePending();
            completeConversation(mode, text, createdRoom, base, room.topic);
            if (!mountedRef.current) return;
            sessionIdRef.current = createdRoom;
            if (!voice) {
              // router.replace는 page의 key를 바꿔 화면을 다시 만든다. 주소만 바꾼다.
              onConversationCreated(createdRoom);
              window.history.replaceState(null, "", base + "?conversation=" + encodeURIComponent(createdRoom));
            }
          },
          (audio) => {
            if (!controller.signal.aborted) onAudio?.({ ...audio, text: streamed.slice(0, audio.segmentEnd) });
          },
          (value) => {
            if (controller.signal.aborted || !Array.isArray(value?.steps)) return;
            progress = { startedAt, steps: value.steps };
            sharePending();
            setOwnerProgress(progress);
          });
        if (!data) discardCreatedRoom();
        // 답변을 기다리는 사이 다른 대화방으로 이동했으면 사이드바 목록만 갱신하고, 지금 보이는 다른 대화방 화면·주소는 건드리지 않는다.
        if (!mountedRef.current) {
          if (data) completeConversation(mode, text, String(data.id), base, data.topic);
          return false;
        }
        if (!data) {
          setVoiceReveal(null);
          setSentTurns((previous) => previous.slice(0, -1));
          setMessage("");
          setError("");
          return false;
        }
        sessionIdRef.current = String(data.id);
        setSentTurns(data.turns.map((turn) => ({
          id: turn.id, user: turn.user_text, assistant: turn.assistant_text, progress: savedOwnerProgress(turn),
        })));
        setMessage(text);
        setSelectedQuestion(null);
        completeConversation(mode, text, String(data.id), base, data.topic);
        const lastTurn = data.turns.at(-1);
        return voice ? { text: lastTurn?.assistant_text, conversationId: data.id, messageId: lastTurn?.id,
          initialAudio: data.initialAudio } : true;
      } catch (failure) {
        setVoiceReveal(null);
        discardCreatedRoom();
        setSentTurns((previous) => previous.slice(0, -1));
        setMessage("");
        setError(controller.signal.aborted || failure?.name === "AbortError"
          ? "" : failure.message ?? "메시지를 보내지 못했습니다. 다시 시도해 주세요.");
        return false;
      } finally {
        // 공유를 먼저 끝내 돌아온 화면이 저장된 대화를 다시 불러오게 한다. sending이 꺼지기 전에 지워야 보낸 화면에 중복 턴이 잠깐 붙지 않는다.
        if (pendingKey) setOwnerPending(pendingKey, null);
        streamRef.current = null;
        requestRef.current = false;
        setOwnerProgress(null);
        setSending(false);
      }
    }
  }
  // 음성 세션은 시작할 때 받은 콜백을 끝까지 쓰므로, 매 턴 최신 send(선택 질문·대화 상태)를 호출하도록 ref로 넘긴다.
  const sendRef = useRef(send);
  useEffect(() => {
    sendRef.current = send;
  });

  function stopResponse() {
    const activeStream = streamRef.current;
    // 돌아온 화면에서 중지하면 서버에 중지만 요청한다. 보낸 쪽 스트림이 끝나면서 공유가 지워지고 대화를 다시 불러온다.
    if (!activeStream && resumedAnswer) {
      void stopOwnerMessage(jwt, resumedAnswer.requestId).catch(() => {});
      return;
    }
    if (!activeStream) return;
    streamRef.current = null;
    activeStream.controller.abort();
    void stopOwnerMessage(jwt, activeStream.requestId).catch(() => {});
  }
  function stopAudio() {
    const active = audioRef.current;
    if (!active) return;
    audioRef.current = null;
    active.controller.abort();
    void active.context?.close().catch(() => {});
    setAudioMessageId(null);
  }
  async function playAudio(messageId) {
    if (audioRef.current?.messageId === messageId) { stopAudio(); return; }
    stopAudio();
    const id = sessionIdRef.current ?? conversationId;
    if (!jwt || !id || !messageId) return;
    // 클릭한 지금 AudioContext를 만들어야 브라우저 자동 재생 정책에 막히지 않는다.
    const active = { conversationId: id, messageId, controller: new AbortController(), context: new AudioContext() };
    audioRef.current = active;
    setAudioMessageId(messageId);
    setError("");
    try {
      const clickedAt = performance.now();
      let playbackMeasured = false;
      // 구간마다 TTS가 만드는 대로 받은 PCM 조각을 바로 이어 재생한다.
      await playSegmentedAudio({ signal: active.controller.signal,
        playStream: (value, signal, onStart) => playPcmStream({ context: active.context, stream: value.pcm, signal, onStart }),
        onPlaying: () => {
          if (playbackMeasured) return;
          playbackMeasured = true;
          console.info("owner_speech_playback", { messageId, clickToPlaybackMs: Math.round(performance.now() - clickedAt) });
        },
        load: (segment, signal) => getOwnerMessageAudio(jwt, id, messageId, signal, segment),
      });
      if (audioRef.current === active) {
        audioRef.current = null;
        setAudioMessageId(null);
        void active.context.close().catch(() => {});
      }
    } catch {
      if (audioRef.current === active) {
        stopAudio();
        setError("음성 답변을 재생하지 못했습니다. 다시 시도해 주세요.");
      }
    }
  }
  async function removeTurn(index) {
    const turn = sentTurns[index];
    const id = sessionIdRef.current ?? conversationId;
    if (!jwt || !id || !turn?.id || editing || ownerBusy) return;
    setEditing(true);
    setError("");
    try {
      const { data } = await deleteOwnerMessage(jwt, id, turn.id);
      stopAudio();
      if (data?.conversationDeleted) {
        deleteConversation(mode, String(id));
        sessionIdRef.current = null;
        setSentTurns([]);
        setMessage("");
        router.replace(base);
        return;
      }
      setSentTurns((previous) => previous.filter((item) => item.id !== turn.id));
    } catch (failure) {
      setError(failure.response?.data?.message ?? "메시지를 삭제하지 못했습니다.");
    } finally {
      setEditing(false);
    }
  }
  // 정정·재생성 답변을 기존 답변 자리에 스트리밍한다. 실패하거나 중단되면 원래 발언·답변으로 되돌린다.
  async function rewriteTurn(turn, userText, request) {
    const controller = new AbortController();
    const requestId = createUuid();
    const replaceTurn = (update) => setSentTurns((previous) =>
      previous.map((item) => item.id === turn.id ? update(item) : item));
    streamRef.current = { controller, requestId };
    setEditing(true);
    setRegeneratingTurn(turn.id);
    setError("");
    stopAudio();
    replaceTurn((item) => ({ ...item, user: userText, assistant: "", progress: null }));
    setOwnerProgress({ startedAt: Date.now(), steps: null });
    try {
      const data = await request(requestId, controller.signal, (delta) => {
        if (controller.signal.aborted) return;
        replaceTurn((item) => ({ ...item, assistant: item.assistant + delta }));
      }, (value) => {
        if (controller.signal.aborted || !Array.isArray(value?.steps)) return;
        setOwnerProgress((current) => (current ? { ...current, steps: value.steps } : current));
      });
      if (!data) {
        replaceTurn(() => turn);
        return null;
      }
      setSentTurns(data.turns.map((item) => ({
        id: item.id, user: item.user_text, assistant: item.assistant_text, progress: savedOwnerProgress(item),
      })));
      return data;
    } catch (failure) {
      replaceTurn(() => turn);
      throw failure;
    } finally {
      if (streamRef.current?.requestId === requestId) streamRef.current = null;
      setOwnerProgress(null);
      setRegeneratingTurn(null);
      setEditing(false);
    }
  }
  async function regenerateTurn(index) {
    const turn = sentTurns[index];
    const id = sessionIdRef.current ?? conversationId;
    if (viewer || !jwt || !id || !turn?.id || editing || ownerBusy) return;
    setAnswerFeedback((previous) => ({ ...previous, [index]: "답변을 다시 작성하고 있어요…" }));
    try {
      const data = await rewriteTurn(turn, turn.user, (requestId, signal, onDelta, onStatus) =>
        regenerateOwnerMessage(jwt, id, turn.id, requestId, signal, onDelta, onStatus));
      setAnswerFeedback((previous) => ({ ...previous, [index]: data ? "답변을 다시 작성했어요." : undefined }));
    } catch (failure) {
      setAnswerFeedback((previous) => ({ ...previous,
        [index]: failure.message ?? "답변을 다시 작성하지 못했습니다. 다시 시도해 주세요.",
      }));
    }
  }
  async function saveCorrection(event) {
    event.preventDefault();
    const text = correction.trim();
    const turn = sentTurns[correctingTurn];
    const id = sessionIdRef.current ?? conversationId;
    if (!text || !jwt || !id || !turn?.id || editing || ownerBusy) return;
    // 정정한 발언 아래에 새 답변이 나오는 모습을 보이도록 모달을 먼저 닫는다.
    closeModal();
    setAnswerFeedback({});
    try {
      await rewriteTurn(turn, text, (requestId, signal, onDelta, onStatus) =>
        correctOwnerMessage(jwt, id, turn.id, text, requestId, signal, onDelta, onStatus));
    } catch (failure) {
      setError(failure.message ?? "발언을 정정하지 못했습니다.");
    }
  }
  const questionSets = defaultQuestionSets;
  const ownerQuestions = questionDomains.map((category) => ({
      ...category,
      text: suggestedQuestions.find((question) => question.domain === category.domain)?.text ?? category.fallback[0],
  }));
  const featuredQuestion = ownerQuestions.find((question) => question.domain === featuredDomain) ?? ownerQuestions[0];

  function moveQuestion(direction) {
      const index = ownerQuestions.findIndex((question) => question.domain === featuredDomain);
      const question = ownerQuestions[(index + direction + ownerQuestions.length) % ownerQuestions.length];
      setFeaturedDomain(question.domain);
      setSelectedQuestion(question.text);
  }
  return (
    <div className="relative flex h-full min-h-0">
      <div
        data-chat-scroll={empty ? "" : undefined}
        className={`flex h-full min-h-0 min-w-0 flex-1 flex-col ${empty ? "overflow-y-auto overscroll-contain" : ""}`}
      >
        {viewer && (
          <header className="flex shrink-0 flex-col justify-center p-[22px_28px] [border-bottom:1px_solid_var(--line)] min-h-[110px] [&_h2]:mb-3 [&_p]:text-[14px] [&_p]:mb-0 [&_h2_.ui-badge]:ml-3 [&_h2_.ui-badge]:[vertical-align:middle] [@media(max-width:_760px)]:p-5 [@media(max-width:_760px)]:[&_h2]:text-[18px]">
            <h2 className={viewerBlocked ? undefined : "pr-28"}>
              <>
                {viewerBlocked ? "AI 대변인" : `${ownerName}님의 AI 대변인`}{" "}
                {level && <Badge>{level}</Badge>}
              </>
            </h2>
            <p className="ui-muted text-muted">
              {viewerBlocked
                ? "초대를 수락한 클론을 선택하면 대화할 수 있어요."
                : `AI가 ${ownerName}님을 대신해 답변합니다.`}
            </p>
          </header>
        )}
        <div
          ref={messageListRef}
          data-chat-scroll={empty ? undefined : ""}
          role={empty ? undefined : "region"}
          aria-label={empty ? undefined : "대화 내용"}
          tabIndex={empty ? undefined : 0}
          onScroll={empty ? undefined : (event) => updateScrollPosition(event.currentTarget)}
          className={`px-7 pt-6 [@media(max-width:_760px)]:px-5 [@media(max-width:_760px)]:pt-5 ${empty ? "mt-auto shrink-0 pb-1" : `min-h-0 flex-1 overflow-y-auto overscroll-contain pb-6 focus-visible:-outline-offset-2 [@media(max-width:_760px)]:pb-5 [@media(min-width:_1600px)]:pt-8`}`}
        >
          {empty ? (
            !viewer ? (
                <section aria-label="새 대화 안내" className="mx-auto w-full max-w-200 text-center">
                    {/* 404 화면과 같은 생각하는 마스코트. 말풍선이 오른쪽에 있어 얼굴이 글 가운데 오도록 오른쪽으로 옮긴다. */}
                    <div className="mx-auto mb-5 w-48 translate-x-[14%] [@media(max-width:_760px)]:mb-3 [@media(max-width:_760px)]:w-36" aria-hidden="true">
                        <EvermeMascot thinking />
                    </div>
                    <h1 className="mb-2 text-[clamp(22px,3vw,34px)] font-bold leading-tight tracking-tight text-balance">
                        오늘은 어떤 이야기를 나눠볼까요?
                    </h1>
                    <p className="m-0 text-muted">오늘의 일상부터 오래 간직한 기억까지, 편하게 이야기해 주세요.</p>
                    <p className="m-0 mt-2 text-sm text-muted">나눈 이야기가 쌓일수록 AI 클론이 나를 더 잘 이해해요.</p>
                    {/* 위 안내와 추천 질문을 구분선과 라벨로 나눈다. */}
                    <div aria-hidden="true" className="mx-auto mt-8 mb-5 flex w-full max-w-120 items-center gap-3 text-xs font-medium text-muted before:h-px before:flex-1 before:bg-line after:h-px after:flex-1 after:bg-line">
                        <span key={questionSkipped ? "free" : "question"} className="transition-opacity duration-300 ease-out starting:opacity-0 motion-reduce:transition-none">
                            {questionSkipped ? "자유롭게 이야기하기" : "오늘의 추천 질문"}
                        </span>
                    </div>
                    <div aria-live="polite" aria-atomic="true" className="flex w-full flex-col items-center leading-[1.8]">
                        {/* "추천 질문 보기"·"자유롭게 이야기하기"로 바꾸면 새 내용이 살짝 아래에서 떠오르며 나타난다(key로 다시 그려 @starting-style 적용). */}
                        <div key={questionSkipped ? "free" : "question"}
                            className="flex w-full flex-col items-center transition-[opacity,translate] duration-300 ease-out starting:translate-y-2 starting:opacity-0 motion-reduce:transition-none">
                        {questionSkipped ? <>
                            <p className="m-0 text-[17px] font-normal">나누고 싶은 이야기를 편하게 들려주세요.</p>
                            <Button variant="secondary" className="mt-4 [&.ui-button]:h-8 [&.ui-button]:w-40 [&.ui-button]:min-h-8 [&.ui-button]:rounded-full [&.ui-button]:px-3 [&.ui-button]:py-1 [&.ui-button]:text-xs [&.ui-button]:font-medium" onClick={() => {
                                setQuestionSkipped(false);
                                setSelectedQuestion(topicsLoading || topicsError ? null : featuredQuestion.text);
                            }}><Icon name="chat" size={14} />추천 질문 보기</Button>
                        </> : topicsLoading ? <p role="status" className="m-0 text-muted">이야기 시작 질문을 불러오고 있어요…</p>
                            : topicsError ? <div>
                                <p className="m-0 text-muted">질문을 불러오지 못했어요. 직접 이야기를 시작해도 좋아요.</p>
                                <Button variant="secondary" className="mt-2 [&.ui-button]:min-h-8 [&.ui-button]:rounded-full [&.ui-button]:px-3 [&.ui-button]:py-1 [&.ui-button]:text-xs [&.ui-button]:font-medium" onClick={() => setTopicsRetry((current) => current + 1)}>다시 시도</Button>
                            </div> : <>
                                {/* "다음 질문"으로 넘기면 새 질문이 오른쪽에서 밀려 들어온다. 버튼은 제자리에 둔다. */}
                                <div key={featuredQuestion.domain}
                                    className="flex flex-col items-center transition-[opacity,translate] duration-300 ease-out starting:translate-x-6 starting:opacity-0 motion-reduce:transition-none">
                                    <strong className="rounded-full bg-green-light px-3 py-0.5 text-xs font-bold text-green">나의 {featuredQuestion.label}</strong>
                                    <p className="m-0 mt-2 text-[17px] font-normal text-balance">“{featuredQuestion.text}”</p>
                                </div>
                                <div className="mt-4 flex items-center justify-center gap-2 [&_.ui-button]:min-h-8 [&_.ui-button]:rounded-full [&_.ui-button]:px-3 [&_.ui-button]:py-1 [&_.ui-button]:text-xs [&_.ui-button]:font-medium">
                                    <Button variant="secondary" className="[&.ui-button]:h-8 [&.ui-button]:w-40" onClick={() => {
                                        setSelectedQuestion(null);
                                        setQuestionSkipped(true);
                                    }}><Icon name="chat" size={14} />자유롭게 이야기하기</Button>
                                    <Button variant="secondary" onClick={() => moveQuestion(1)}>
                                        다음 질문
                                    </Button>
                                </div>
                            </>}
                        </div>
                    </div>
                </section>
            ) : <div className="mx-auto w-full max-w-200 text-center">
              {/* 404 화면과 같은 생각하는 마스코트. 말풍선이 오른쪽에 있어 얼굴이 글 가운데 오도록 오른쪽으로 옮긴다. */}
              <div className="mx-auto mb-5 w-48 translate-x-[14%] [@media(max-width:_760px)]:mb-3 [@media(max-width:_760px)]:w-36" aria-hidden="true">
                <EvermeMascot thinking />
              </div>
              <h1 className="mb-2 text-[clamp(22px,3vw,34px)] font-bold leading-tight tracking-tight text-balance">
                {`${ownerName}님에 대해 무엇이 궁금하세요?`}
              </h1>
              <p className="m-0 text-muted">AI 대변인이 공유된 이야기와 기억을 바탕으로 답해요.</p>
              {/* 소유자는 접근 기록(AccessHistory)에서 정보이용자의 질문 원문을 본다. 질문하기 전에 알린다. */}
              <p className="m-0 mt-2 text-sm text-muted">
                음성으로 한 질문을 포함해 질문 내용은 {ownerName}님이 접근 기록에서 볼 수 있어요.
              </p>
            </div>
          ) : viewerBlocked && revokedAt ? (
            // 권한이 바뀌어 가린 경우: 실패가 아니라 기록 주인의 공개 범위를 지키는 조치로 안내한다.
            <section
              role="status"
              aria-labelledby="viewer-revoked-title"
              className="mx-auto w-full max-w-160 py-10 text-center"
            >
              <h2 id="viewer-revoked-title" className="mb-3">
                이 대화는 더 이상 볼 수 없어요
              </h2>
              <p className="mb-2 text-ink">
                공유 권한이 바뀌어 이 대화와 이전 답변을 함께 가렸어요. 초대한 분이 권한을 거두었거나 기간이 끝났을 수 있어요.
              </p>
              <p className="mb-6 text-sm text-muted">
                기록 주인이 정한 공개 범위를 지키기 위한 보호 조치예요 ·{" "}
                {revokedAt.toLocaleTimeString("ko-KR", { hour: "numeric", minute: "2-digit" })}에 확인했어요
              </p>
              <div className="flex flex-wrap justify-center gap-3">
                <Button href="/viewer/invitations" variant="secondary">
                  받은 초대 확인
                </Button>
                <Button href="/viewer/clones">이용 가능 클론 보기</Button>
              </div>
            </section>
          ) : viewerBlocked ? (
            <div className="mx-auto w-full max-w-200 py-10 text-center">
              <p role="alert" className="mb-4 text-muted">
                {viewerBlocked}
              </p>
              <Button href="/viewer/clones" variant="secondary">
                이용 가능 클론 보기
              </Button>
            </div>
          ) : viewerLoading || viewerLoadError ? (
            <p
              role={viewerLoadError ? "alert" : "status"}
              className="mx-auto w-full max-w-200 py-10 text-center text-muted"
            >
              {viewerLoadError || "대화를 불러오는 중이에요..."}
            </p>
          ) : (
            <div className="mx-auto w-full max-w-200 space-y-8 py-4">
                {!viewer && shownOpeningQuestion && (
                    <article aria-label="AI 추천 질문" className="relative flex flex-col items-start gap-3 pl-16 leading-[1.8] [@media(max-width:_760px)]:pl-12">
                        {turns.length === 0 && (
                            <div aria-hidden="true" className="absolute left-0 top-5 size-14 rounded-full bg-green-light p-0.5 [@media(max-width:_760px)]:size-10">
                                <EvermeMascot animated={false} />
                            </div>
                        )}
                        <span className="text-xs font-medium text-muted">EVERME</span>
                        <p className="m-0 whitespace-pre-wrap break-words">{shownOpeningQuestion}</p>
                    </article>
                )}
              {turns.map((turn, index) => (
                <Fragment key={index}>
                    <article
                      className="group/message ml-auto flex w-fit max-w-[85%] flex-col items-end gap-1 [@media(max-width:_760px)]:max-w-[95%]"
                      aria-label="내 메시지"
                    >
                      <p className="m-0 rounded-[18px] bg-green-light px-4 py-2 leading-[1.7] whitespace-pre-wrap break-words [overflow-wrap:anywhere]">
                        {turn.user}
                      </p>
                      {!viewer && (
                        <div className="flex items-center gap-1 text-muted opacity-0 pointer-events-none group-hover/message:opacity-100 group-hover/message:pointer-events-auto group-focus-within/message:opacity-100 group-focus-within/message:pointer-events-auto [@media(hover:none)]:opacity-100 [@media(hover:none)]:pointer-events-auto">
                          <button
                            type="button"
                            className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
                            onClick={() => {
                              setCorrectingTurn(index);
                              setCorrection(turn.user);
                              setModal("correct");
                            }}
                            aria-label="발언 정정"
                            title="발언 정정"
                            disabled={editing || ownerBusy || voiceActive}
                          >
                            <Icon name="edit" size={17} />
                          </button>
                          <button
                            type="button"
                            className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
                            aria-label="메시지 삭제"
                            title="메시지 삭제"
                            onClick={() => removeTurn(index)}
                          >
                            <Icon name="trash" size={17} />
                          </button>
                        </div>
                      )}
                    </article>
                  <article
                    className="group/message relative flex flex-col items-start gap-3 pl-16 leading-[1.8] break-words [overflow-wrap:anywhere] [&_p]:m-0 [@media(max-width:_760px)]:pl-12"
                    aria-label="AI 답변"
                  >
                    {index === turns.length - 1 && (
                      <div className="absolute left-0 top-5 size-14 rounded-full bg-green-light p-0.5 [@media(max-width:_760px)]:size-10">
                        {/* 대변인·사용자 대화 모두 답변을 만드는 동안에는 마스코트가 가끔 눈을 깜빡이고 둘러본다(움직임 줄이기 설정이면 멈춤). */}
                        <EvermeMascot animated={viewer ? Boolean(turn.pending || turn.voicingAt != null) : ownerBusy} />
                      </div>
                    )}
                    <span className="block text-[12px] font-medium text-muted">
                      {viewer ? `${ownerName}님의 AI 대변인` : "EVERME"}
                    </span>
                    <div data-answer className="relative max-w-full space-y-4 py-1">
                      {viewer ? (
                        turn.pending || turn.voicingAt != null ? (
                          <>
                            <ViewerProgress
                              steps={turn.voicingAt != null && turn.steps?.at(-1)?.stage !== "voicing" ? [...(turn.steps ?? []), { stage: "voicing", atMs: turn.voicingAt }] : turn.steps}
                              startedAt={turn.startedAt} compact={Boolean(turn.draft)} />
                            {turn.draft && (
                              // 검증 전 초안: 근거 확인이 끝나면 확인된 답변으로 바뀌고, 확인에 실패하면 지워진다.
                              // 확정된 답변처럼 읽히지 않게 안내를 먼저 두고 초안은 흐린 글씨로 보여 준다.
                              <div className="space-y-1.5">
                                <p className="text-xs font-semibold text-muted">근거 확인 전 초안이라 바뀌거나 지워질 수 있어요</p>
                                <DraftText text={turn.draft} />
                              </div>
                            )}
                          </>
                        ) : turn.error ? (
                          // 실패한 질문: 이유와 함께 같은 질문을 다시 보낼 수 있게 한다(마지막 질문만).
                          <div className="flex flex-col items-start gap-3">
                            <p role="alert" className="font-semibold text-[#946015]">{turn.error}</p>
                            {turn.draftDiscarded && (
                              <p className="text-sm text-muted">
                                근거를 확인하지 못한 초안은 보여 드리지 않아요.
                              </p>
                            )}
                            {index === turns.length - 1 && !viewerBlocked && viewerContinuable && (
                              <Button variant="secondary" onClick={() => retryViewer(turn)}>
                                <Icon name="refresh-single" size={16} />
                                다시 묻기
                              </Button>
                            )}
                          </div>
                        ) : !turn.response ? (
                          <p role="alert" className="text-muted">
                            저장된 답변이 없어요.
                          </p>
                        ) : turn.response.hidden ? (
                          <p className="text-muted">
                            현재 접근 범위로는 볼 수 없는 답변이에요.
                          </p>
                        ) : (
                          <>
                            <ProgressSummary progress={turn.response.progress} />
                            {/* 확실·일부 불확실 같은 답변 라벨은 두지 않는다. 판정과 근거는 응답 근거 창에서 본다. */}
                            <AnswerText
                              response={turn.response}
                              shown={turn.voiceShown != null && turn.speechLength ? turn.voiceShown / turn.speechLength : null}
                              onShowSource={(claimIndex) => {
                                setEvidenceCollapsed(false);
                                setEvidenceTurn(index);
                                setEvidenceTarget({ claim: claimIndex, at: Date.now() });
                              }}
                            />
                          </>
                        )
                      ) : (
                        !visibleAssistant(turn, index) && ((ownerBusy && index === turns.length - 1) || index === voiceHiddenIndex || (turn.id && regeneratingTurn === turn.id)) ? (
                          <OwnerProgress key={index === voiceHiddenIndex ? voiceReveal.startedAt : "progress"}
                            progress={(turn.id && regeneratingTurn === turn.id) || (sending && index === turns.length - 1)
                              ? ownerProgress : resumedAnswer && index === turns.length - 1 ? resumedAnswer.progress : null}
                            voice={index === voiceHiddenIndex ? voiceReveal : null} />
                        ) : (
                        <>
                          {turn.progress && <ProgressSummary progress={turn.progress} />}
                          <p>
                            {visibleAssistant(turn, index) ??
                              "가족과 함께한 따뜻한 시간이었겠어요. 오늘 저녁에서 가장 기억에 남는 순간은 무엇인가요?"}
                          </p>
                        </>
                        )
                      )}
                    </div>
                    <div className="-mt-2 flex items-center gap-1 text-muted opacity-0 pointer-events-none group-hover/message:opacity-100 group-hover/message:pointer-events-auto group-focus-within/message:opacity-100 group-focus-within/message:pointer-events-auto [@media(hover:none)]:opacity-100 [@media(hover:none)]:pointer-events-auto">
                      {!viewer && turn.id && turn.assistant && index !== voiceHiddenIndex && <button type="button"
                        className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
                        aria-label={audioMessageId === turn.id ? "음성 중단" : "답변 음성 재생"}
                        title={audioMessageId === turn.id ? "음성 중단" : "답변 음성 재생"}
                        disabled={voiceActive}
                        onClick={() => playAudio(turn.id)}>
                        <Icon name={audioMessageId === turn.id ? "stop" : "speaker"} size={17} />
                      </button>}
                      <button
                        type="button"
                        className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
                        aria-label="답변 복사"
                        title="답변 복사"
                        onClick={async (event) => {
                          const answer = event.currentTarget
                            .closest("article")
                            .querySelector("[data-answer]");
                          const text = Array.from(
                            answer.querySelectorAll("p, small"),
                            (element) => element.innerText,
                          ).join("\n\n");
                          try {
                            await navigator.clipboard.writeText(text);
                            setAnswerFeedback((previous) => ({
                              ...previous,
                              [index]: "복사했어요.",
                            }));
                          } catch {
                            setAnswerFeedback((previous) => ({
                              ...previous,
                              [index]: "복사하지 못했어요. 다시 시도해 주세요.",
                            }));
                          }
                        }}
                      >
                        <Icon name="copy" size={17} />
                      </button>
                      {!viewer && turn.id && turn.assistant && index !== voiceHiddenIndex && <button
                        type="button"
                        className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green disabled:opacity-50"
                        aria-label="답변 새로고침"
                        title="답변 새로고침"
                        aria-busy={regeneratingTurn === turn.id}
                        disabled={editing || ownerBusy || voiceActive}
                        onClick={() => regenerateTurn(index)}
                      >
                        <Icon name="refresh" size={17} />
                      </button>}
                      <span role="status" className="ml-2 text-[12px]">
                        {answerFeedback[index]}
                      </span>
                    </div>
                  </article>
                </Fragment>
              ))}
            </div>
          )}
        </div>
        <div className={`relative shrink-0 bg-page p-[8px_28px_16px] [&_>_small]:block [&_>_small]:text-center [@media(max-width:_760px)]:p-[8px_20px_20px] ${viewer ? "[@media(max-width:_760px)]:[&_>_small]:text-xs" : "[@media(max-width:_760px)]:[&_>_small]:text-[10px]"} ${empty ? "mb-auto" : ""}`}>
          {!empty && showJump && (
            <button
              type="button"
              className="absolute bottom-full left-1/2 z-10 mb-2 flex size-11 -translate-x-1/2 cursor-pointer items-center justify-center rounded-full bg-white text-green shadow-[0_4px_16px_#17212b22] hover:bg-green-light"
              aria-label="최신 메시지로 이동"
              title="최신 메시지로 이동"
              onClick={jumpToLatest}
            >
              <span className="rotate-180">
                <Icon name="chevron-up" />
              </span>
            </button>
          )}
          {loading && <p role="status" className="text-center text-muted">대화를 불러오는 중…</p>}
          {error && <p role="alert" className="text-center text-muted">{error}</p>}
          {viewer && !viewerBlocked && !viewerContinuable ? (
            <div className="mx-auto mb-2 flex w-full max-w-200 flex-wrap items-center justify-center gap-3 text-center text-muted">
              <p role="status" className="m-0">
                접근 범위가 바뀌어 이 대화는 이어갈 수 없어요.
              </p>
              <Button
                variant="secondary"
                href={`/viewer/chat?owner=${encodeURIComponent(ownerEmail ?? "")}`}
              >
                새 대화 시작
              </Button>
            </div>
          ) : (
            !viewerBlocked && <ChatInput key={`${authRevision}:${authenticated}:${viewer}:${conversationId ?? "new"}`} jwt={jwt} onSend={send} onStop={viewer ? stopViewerResponse : stopResponse}
              onVoiceTurn={viewer && !clone ? undefined : (text, onAudio) => sendRef.current(text, { voice: true, onAudio })}
              voiceApi={viewer ? viewerVoiceApi : undefined}
              onVoiceStart={() => { stopAudio(); setVoiceActive(true); }}
              onVoiceEnd={() => { setVoiceActive(false); setVoiceReveal(null); revealViewerVoiceAnswer(); }}
              onVoiceReveal={viewer ? revealViewerVoiceAnswer : revealVoiceAnswer}
              generating={viewer ? viewerPending : ownerBusy} disabled={loading || editing} />
          )}
          <small className="ui-muted text-muted">
            {viewer
              ? `질문 내용은 ${ownerName}님이 볼 수 있어요. AI 답변은 참고용이며, 본인의 의사결정이나 동의를 대신하지 않습니다.`
              : "AI가 내용을 잘못 이해하거나 부정확하게 답할 수 있어요."}
          </small>
        </div>
      </div>
      {/* 사용자 AI 대화가 시작된 뒤에만 AI가 나를 얼마나 이해했는지 오른쪽 위에 보여 준다. 첫 화면은 안내·추천 질문에 집중한다. */}
      {!viewer && !empty && <SelfAnalysisPanel />}
      {modal === "correct" && (
        <Modal title="발언 정정" onClose={closeCorrectionModal}>
          <form onSubmit={saveCorrection}>
            {error && <p role="alert" className="mb-3 text-sm text-red-600">{error}</p>}
            <Field
              label="정정할 발언"
              value={correction}
              onChange={(event) => setCorrection(event.target.value)}
              required
            />
            <div className="flex gap-3 mt-9 [&_.ui-button]:flex-1">
              <Button variant="secondary" onClick={closeModal} disabled={editing}>
                취소
              </Button>
              <Button type="submit" disabled={editing}>{editing ? "답변을 다시 작성하고 있어요…" : "수정하고 다시 답변받기"}</Button>
            </div>
          </form>
        </Modal>
      )}
      {/* 답변이 도착하면 화면 낭독기가 읽는다(진행 상태 문구는 답변이 오면 사라져 알림이 없었다). */}
      {viewer && (
        <p className="sr-only" role="status" aria-live="polite">
          {answerNotice}
        </p>
      )}
      {viewer && !viewerBlocked && (
        // 사용자 대화의 "자기 분석 현황" 창과 같은 공용 틀(FloatingPanel)을 쓴다. 너비는 400px.
        // 다만 그 창이 숨는 좁은 화면(1120px 미만·760px 이하)에서도 근거는 봐야 하므로 숨기지 않는다.
        // 근거를 확인하는 중(스켈레톤)에는 창을 최대 높이로 펼쳐 둬, 근거가 채워질 때 창 높이가 튀지 않게 한다(좁은 화면은 max-h가 우선).
        // 접고 펼 때 움직인다(animated). 스켈레톤 높이 고정은 펼친 동안만 걸어 접히는 동안 빈 창이 남지 않게 하고,
        // 내용은 접히는 애니메이션이 끝날 때까지 남겨 둔다(bodyMounted). 아주 좁은 화면에서는 본문이 창 너비를 넘지 않게 한다.
        <FloatingPanel panel={evidencePanel} title="응답 근거" bodyId="answer-evidence" widthClass="w-[400px]" animated
          className={`${evidenceCollapsed ? "" : "has-[[data-evidence-skeleton]]:h-[calc(100%-48px)]"} max-w-[calc(100%-48px)] [@media(max-width:_760px)]:max-h-[55%]`}
          titleHidden={evidenceCollapsed && evidencePanel.narrow && Boolean(evidenceSummary)}
          summary={evidenceSummary ? <strong>{evidenceSummary}</strong> : null}
          bodyClassName="flex min-h-0 flex-col border-t border-line [@media(max-width:_760px)]:max-w-full">
            {evidencePanel.bodyMounted && (selectedTurn ? (
              <EvidencePanel key={selectedTurn.response?.messageId ?? selectedIndex}
                response={selectedTurn.response ?? {}} pending={!selectedTurn.response}
                conversationId={viewerSessionId} level={level}
                target={selectedIndex === evidenceTurn ? evidenceTarget : null} />
            ) : (
              <p className="m-0 w-fit p-5 text-sm text-muted">답변이 도착하면 근거가 여기에 표시됩니다.</p>
            ))}
        </FloatingPanel>
      )}
    </div>
  );
}

// 종합 신뢰성은 서버가 별도 LLM 판정(ViewerPrompts.ANSWER_RELIABILITY)으로 매긴 점수다.
// 인용 출처가 답변 문장을 얼마나 뒷받침하는지를 보며, 검색 유사도와는 다르다. 판정이 없거나 아직 판정 중(PENDING)이면 null이다.
function reliabilityOf(response) {
  const score = response.reliability?.score;
  return typeof score === "number" ? Math.round(Math.min(Math.max(score, 0), 100)) : null;
}

// 판단 후보의 '다른 가능성'을 붙일 추론 문장: 1순위 후보와 인용 기록이 가장 많이 겹치는 추론 문장(같으면 앞 문장). 없으면 -1.
function candidateHost(claims, top) {
  const topIds = new Set(top.evidenceIds ?? []);
  let host = -1;
  let best = -1;
  claims.forEach((claim, index) => {
    if (claim.type !== "INFERENCE") return;
    const overlap = (claim.evidenceIds ?? []).filter((id) => topIds.has(id)).length;
    if (overlap > best) {
      host = index;
      best = overlap;
    }
  });
  return host;
}

// 판단 후보의 뒷받침 비율 막대와 숫자. 막대는 꾸밈이고 숫자를 글자로 함께 보여 준다(추론과 같은 파란색).
function SupportBar({ value }) {
  const percent = Math.min(Math.max(Number(value) || 0, 0), 100);
  return (
    <span className="ml-auto flex shrink-0 items-center gap-2">
      <span aria-hidden="true" className="block h-1.5 w-20 overflow-hidden rounded-full bg-[#edf2ff]">
        <span className="block h-full rounded-full bg-[#496aa8]" style={{ width: `${percent}%` }} />
      </span>
      <span className="w-9 text-right tabular-nums text-muted">{percent}%</span>
    </span>
  );
}

// 다른 가능성의 뒷받침 정도를 1순위 후보와 비교한 말로 바꾼다(비율 숫자와 함께 보여 준다).
function supportLabel(probability, top) {
  if (probability >= top * 0.8) return "비슷하게 뒷받침돼요";
  if (probability >= top * 0.4) return "덜 뒷받침돼요";
  return "근거가 약해요";
}

// 문장별 근거 판정 결과를 화면 문구로 바꾼다.
const claimVerdicts = {
  SUPPORTED: { label: "원문으로 확인", tone: "" },
  PARTIAL: { label: "일부만 확인", tone: "amber" },
  UNSUPPORTED: { label: "근거 부족", tone: "amber" },
  REASONABLE: { label: "타당한 추론", tone: "blue" },
  WEAK: { label: "약한 추론", tone: "amber" },
};

// 종합 신뢰성 점수를 정보이용자에게는 세 단계 말로 보여 주고, 정확한 판정 점수는 그 아래에 함께 적는다.
const matchLevels = [
  { min: 70, label: "높음", filled: 3 },
  { min: 40, label: "보통", filled: 2 },
  { min: 0, label: "낮음", filled: 1 },
];

// AI 판단이므로 추론과 같은 파란색을 쓴다. 단계는 항상 글자로도 표시한다(막대만으로 구분하지 않는다).
function MatchLevel({ value }) {
  const level = matchLevels.find((item) => value >= item.min);
  return (
    <p className="m-0 flex items-center gap-3">
      <span className="flex gap-1" aria-hidden="true">
        {[0, 1, 2].map((step) => (
          <span
            key={step}
            className={`h-2.5 w-8 rounded-full border border-[#496aa8] ${step < level.filled ? "bg-[#496aa8]" : "bg-white"}`}
          />
        ))}
      </span>
      <strong className="text-[15px] font-bold text-[#3d5a94]">{level.label}</strong>
    </p>
  );
}


// 종합 신뢰성 설명·불확실성 메모·문장별 판정 메모·추론 근거는 각각 다른 AI 호출이 써서 같은 말을 되풀이하기 쉽다.
// 글자 두 개씩 묶은 조각이 짧은 쪽 기준으로 55% 이상 겹치면 같은 내용으로 보고, 먼저 보인 문장만 남긴다.
// (예: "최근 시청 여부는 확인되지 않았다"와 "…최근 시청 여부는 확인되지 않아요" 0.92, 서로 다른 내용은 0.2 안팎)
const DUPLICATE_OVERLAP = 0.55;

function textGrams(text) {
  const plain = (text ?? "").replace(/[^\p{L}\p{N}]/gu, "");
  const grams = new Set();
  for (let index = 0; index < plain.length - 1; index++) grams.add(plain.slice(index, index + 2));
  return grams;
}

function sentencesOf(text) {
  return (text ?? "").split(/(?<=[.!?。])\s+/).map((sentence) => sentence.trim()).filter(Boolean);
}

// 이미 보인 문장들과 겹치지 않는 문장만 남긴다. seen에 남긴 문장을 더한다.
function freshText(text, seen) {
  const kept = sentencesOf(text).filter((sentence) => {
    const grams = textGrams(sentence);
    if (!grams.size) return false;
    const repeated = seen.some((other) => {
      let shared = 0;
      for (const gram of grams) if (other.has(gram)) shared++;
      return shared / Math.min(grams.size, other.size) >= DUPLICATE_OVERLAP;
    });
    if (!repeated) seen.push(grams);
    return !repeated;
  });
  return kept.join(" ");
}

// 성향 분석 출처의 근거: 분석 이유와, 그 점수를 매길 때 쓴 소유자 대화 원문(서버가 현재 접근 등급으로 다시 확인한 것).
// 원문은 발언마다 왼쪽 회색 세로선으로 구분한다. 바깥 출처의 초록 세로선 안쪽이라 색을 낮추고, 상자는 겹치지 않는다.
function ProfileBasis({ source }) {
  const reason = typeof source.value?.reason === "string" ? source.value.reason.trim() : "";
  const records = Array.isArray(source.basisRecords) ? source.basisRecords : [];
  const hidden = Number(source.hiddenBasisCount) || 0;
  if (!reason && !records.length && !hidden) return null;
  return (
    <div className="mt-2 space-y-2">
      {reason && <p className="m-0 text-sm leading-[1.6] text-muted">{reason}</p>}
      {records.length > 0 && (
        <div className="mt-3">
          <p className="m-0 text-xs font-semibold text-muted">분석에 쓴 대화</p>
          <ul className="m-0 mt-1 space-y-2 p-0">
            {records.map((record) => {
              const date = recordedDate(record.recordedAt);
              return (
                <li key={record.id} className="list-none border-l-2 border-line pl-3 text-sm leading-[1.6] text-ink">
                  <span className="whitespace-pre-line break-words">{record.content}</span>
                  {date && <span className="ml-2 text-xs text-muted">{date}</span>}
                </li>
              );
            })}
          </ul>
        </div>
      )}
      {hidden > 0 && (
        <p className="m-0 text-xs text-muted">현재 접근 등급 밖이거나 찾을 수 없는 대화 {hidden}건은 가렸어요.</p>
      )}
    </div>
  );
}

// 응답 근거가 확정되기 전(판정·원문 재확인 중) 창에 보이는 자리 표시. 실제 창의 구획(일치 정도 → 문장별 판단)과 같은 순서로 그린다.
// 움직임 줄이기를 켠 사용자에게는 깜빡이지 않는다(motion-safe). 화면 낭독기에는 상태 문구 하나만 읽힌다.
function SkeletonBar({ className = "" }) {
  return <span aria-hidden="true" className={`block rounded-md bg-line motion-safe:animate-pulse ${className}`} />;
}

function EvidenceSkeleton() {
  // 창이 최대 높이로 펼쳐지므로 문장 카드 자리를 넉넉히(10개) 그려 창을 채운다. 넘치는 부분은 창 밖으로 잘린다(스크롤 없음).
  const cards = 10;
  return (
    <div role="status" data-evidence-skeleton className="space-y-10 p-6">
      <span className="sr-only">응답 근거를 분석하고 있어요.</span>
      <div>
        <SkeletonBar className="mb-4 h-5 w-36" />
        <div className="flex gap-1">
          {[0, 1, 2].map((step) => (
            <SkeletonBar key={step} className="h-2.5 w-8 rounded-full" />
          ))}
        </div>
        <SkeletonBar className="mt-4 h-4 w-full" />
        <SkeletonBar className="mt-2 h-4 w-4/5" />
      </div>
      <div>
        <SkeletonBar className="mb-4 h-5 w-28" />
        <div className="space-y-5">
          {Array.from({ length: cards }, (_, index) => (
            <div key={index} className="space-y-2">
              <div className="flex gap-2">
                <SkeletonBar className="h-5 w-20 rounded-[7px]" />
                <SkeletonBar className="h-5 w-24 rounded-[7px]" />
              </div>
              <SkeletonBar className="h-4 w-full" />
              <SkeletonBar className="h-4 w-3/5" />
              {/* 출처 자리: 실제 출처처럼 왼쪽 세로선 안에 번호 줄과 원문 줄 */}
              <div className="space-y-1.5 border-l-2 border-line pl-3">
                <SkeletonBar className="h-3 w-28" />
                <SkeletonBar className="h-4 w-full" />
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}

function EvidencePanel({ response, pending = false, conversationId, level, target }) {
  const claimRefs = useRef([]);
  const scrollRef = useRef(null);
  const topRef = useRef(null);
  // FR-069: 출처 원문은 서버가 현재 접근 등급으로 다시 확인한 결과를 쓴다. 저장된 출처와 ID로 합친다.
  // 판정 중에는 출처가 판정과 함께 바뀔 수 있어, 판정이 끝나 저장된 출처를 기준으로 다시 확인한다.
  const canFetch = Boolean(!pending && conversationId && response.messageId);
  const judgePending = response.reliability?.status === "PENDING";
  // messageId: 원문을 다시 확인한 답변. 지금 답변과 다르면 아직 확인 중이다(확정 전에 연 창이 확정 뒤 그대로 이어진다).
  const [evidence, setEvidence] = useState({ messageId: null, error: "", sources: [] });
  const evidenceLoading = canFetch && evidence.messageId !== response.messageId;
  useEffect(() => {
    if (!canFetch || judgePending) return;
    let cancelled = false;
    getAnswerEvidence(conversationId, response.messageId)
      .then(({ data }) => {
        if (!cancelled) setEvidence({ messageId: response.messageId, error: "", sources: data.sources ?? [] });
      })
      .catch((error) => {
        if (!cancelled) {
          setEvidence({ messageId: response.messageId, error: viewerErrorMessage(error), sources: [] });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [canFetch, judgePending, conversationId, response.messageId]);
  const checked = Object.fromEntries(evidence.sources.map((source) => [source.id, source]));
  // 등급 밖으로 확인된 출처는 메모리에 남은 저장 내용까지 버리고 가린다.
  const sources = (response.provenance?.sources ?? []).map((source) =>
    checked[source.id]?.hidden
      ? { id: source.id, type: source.type, similarity: source.similarity, hidden: true }
      : checked[source.id]
        ? { ...source, ...checked[source.id] }
        : source,
  );
  const hiddenCount = sources.filter((source) => source.hidden).length;
  const reliability = reliabilityOf(response);
  // 답변은 먼저 보여 주고 판정은 뒤에 끝난다. 판정이 끝나고 원문 재확인도 끝나 근거가 확정될 때까지 창에는 스켈레톤만 보인다.
  // 판정이 출처를 넓히면 provenance도 판정과 함께 바뀌므로, 확정 전 내용을 먼저 그리지 않는다.
  const judging = judgePending;
  const settling = pending || judging || evidenceLoading;
  // 답변 영역을 눌러 열었으면(claim 없음) 근거가 확정된 뒤 창 맨 위로 스크롤하고 첫 제목에 포커스를 옮긴다.
  // 문장 순번을 받아 연 경우에는 그 문장 카드로 옮긴다.
  useEffect(() => {
    if (!target || settling) return;
    const reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    const behavior = reduce ? "auto" : "smooth";
    if (target.claim == null) {
      topRef.current?.focus({ preventScroll: true });
      scrollRef.current?.scrollTo({ top: 0, behavior });
      return;
    }
    const card = claimRefs.current[target.claim];
    if (!card) return;
    card.focus({ preventScroll: true });
    card.scrollIntoView({ block: "start", behavior });
  }, [target, settling]);
  const claims = Array.isArray(response.claims) ? response.claims : [];
  const uncertainty = response.uncertainty;
  // 칩은 평범하지 않은 경우만 보여 준다(중복 표시를 줄인다).
  // - 사실·추론 문장 수: 아래 문장별 판단 카드와 답변 본문 라벨에 이미 있어 뺀다. 문장 목록이 없는 예전 답변만 유형 칩을 둔다.
  // - 근거 단계: 대부분의 답이 '기록된 대화'라 그때는 빼고, 장기 기억·분석 프로필·현재 대화·근거 부족 등일 때만 둔다.
  // - 불확실성: '확실'은 위의 일치 정도(높음·점수)와 같은 말이라 빼고, 일부 불확실·불확실일 때만 둔다.
  //   근거 부족 답은 서버가 항상 '불확실'로 정하므로 '근거 부족' 칩 하나만 둔다.
  const showStage = response.stage && !["SESSION_RAG", "CONTEXT"].includes(response.stage);
  const showUncertainty = uncertainty?.level && uncertainty.level !== "CERTAIN"
    && !(response.stage === "INSUFFICIENT" && uncertainty.level === "UNCERTAIN");
  // 판단 후보(예측 질문)는 따로 구획을 두지 않고, 답변의 추론 문장 카드 안 '다른 가능성'으로 보여 준다.
  // 1순위 후보는 그 추론 문장 자체라(답변 프롬프트 규칙) 빼고 2·3순위만 둔다. 서버가 뒷받침 비율이 높은 순으로 보낸다.
  const candidateList = Array.isArray(response.candidates) && response.candidates.length >= 2 ? response.candidates : [];
  const alternatives = candidateList.slice(1);
  const alternativeHost = candidateList.length ? candidateHost(claims, candidateList[0]) : -1;
  // 뒷받침 정도는 1순위 후보와 비교한 말과 함께 비율·막대로 보여 줘 후보끼리 차이를 비교할 수 있게 한다.
  // 비율은 실제 선택 확률이 아니라 기록의 상대적 뒷받침이라는 안내를 목록 아래에 둔다.
  // 같은 출처를 다시 보여 주지 않도록, 붙은 추론 문장이 이미 인용한 출처는 뺀다.
  const alternativeList = (items, shownIds) => (
    <ul className="m-0 mt-3 space-y-4 p-0">
      {items.map((candidate, index) => {
        const ids = (candidate.evidenceIds ?? []).filter((id) => !shownIds.includes(id));
        const sameSources = ids.length === 0 && (candidate.evidenceIds ?? []).length > 0;
        return (
          <li key={index} className="list-none text-[15px] leading-[1.7]">
            <div className="mb-1 flex items-center gap-3 text-[12px]">
              <Badge tone="blue">
                {candidate === candidateList[0] ? "가장 뒷받침돼요" : supportLabel(candidate.probability, candidateList[0].probability)}
              </Badge>
              <SupportBar value={candidate.probability} />
            </div>
            <p className="m-0">{candidate.answer}</p>
            {candidate.reasoning && <p className="m-0 mt-1 text-sm text-muted">{candidate.reasoning}</p>}
            {sameSources ? (
              <p className="m-0 mt-1 text-xs text-muted">위 문장과 같은 기록을 근거로 했어요.</p>
            ) : sourceList(ids)}
          </li>
        );
      })}
    </ul>
  );
  const ratioNote = (
    <p className="m-0 mt-3 text-xs text-muted">
      비율은 기록이 각 판단을 얼마나 뒷받침하는지 AI가 비교한 값이에요. 실제로 그렇게 할 확률은 아니에요.
    </p>
  );
  // 종합 신뢰성 설명과 겹치는 문장별 판정 메모는 뺀다(서로 다른 AI 호출이 같은 말을 되풀이하기 쉽다).
  const seen = [];
  freshText(response.reliability?.summary, seen);
  const claimNotes = claims.map((claim, index) => {
    const judged = response.reliability?.claims?.find((item) => Number(item.index) === index + 1);
    // "원문으로 확인"은 배지로 충분해 설명을 붙이지 않는다.
    return judged?.verdict === "SUPPORTED" || !claimVerdicts[judged?.verdict] ? "" : freshText(judged.note, seen);
  });
  const sourceNotices = (
    <>
      {evidence.error && (
        <p role="alert" className="m-0 mb-3 text-sm text-muted">
          원문을 다시 확인하지 못했어요. {evidence.error}
        </p>
      )}
      {hiddenCount > 0 && (
        <p className="m-0 mb-3 text-sm text-muted">
          현재 접근 등급 밖의 출처 {hiddenCount}건은 가렸어요.
        </p>
      )}
    </>
  );
  // 출처 번호는 답변 본문의 [1,2]와 같은 순서(저장된 출처 목록 순서, 1부터)다.
  const sourceNumber = (id) => sources.findIndex((source) => source.id === id) + 1;
  // 문장·판단 후보가 인용한 출처 원문을 카드 안에 보여 준다(따로 있던 출처 목록은 중복이라 없앴다).
  // 등급 밖으로 다시 확인된 출처는 가린다. 유사도는 질문과 출처가 얼마나 비슷한지로, 출처마다 항상 보인다.
  // 출처마다 왼쪽 초록 세로선으로 구분한다(자기 분석 현황의 세부 성향 근거 발언과 같은 표시). 상자는 겹치지 않는다.
  const sourceList = (ids) => {
    // 기본정보는 답변·판정에 사용하되 내부 JSON을 출처 원문으로 표시하지 않는다.
    const cited = (ids ?? []).map((id) => sources.find((source) => source.id === id))
      .filter((source) => source && source.type !== "MEMBER_INFORMATION" && source.id !== "member-information");
    if (!cited.length) return null;
    return (
      <ul className="m-0 mt-4 space-y-2 p-0">
        {cited.map((source) => {
          const match = typeof source.similarity === "number"
            ? Math.round(Math.min(Math.max(source.similarity, 0), 1) * 100)
            : null;
          const meta = recordedDate(source.recordedAt) ?? "";
          return (
            <li key={source.id} className="list-none border-l-2 border-green pl-3 text-sm leading-[1.6]">
              <div className="flex items-center justify-between gap-2 text-muted">
                <span className="font-semibold tabular-nums">출처 {sourceNumber(source.id)}</span>
                {match != null && <span className="tabular-nums">질문과의 유사도 {match}%</span>}
              </div>
              {source.hidden ? (
                <p className="m-0 text-muted">현재 접근 등급으로는 볼 수 없는 출처예요.</p>
              ) : !sourceHasText(source) && evidenceLoading ? (
                <p role="status" className="m-0 text-muted">원문을 확인하는 중이에요...</p>
              ) : (
                <>
                  <p className="m-0 whitespace-pre-line break-words text-ink">{sourceText(source)}</p>
                  {meta && <p className="m-0 mt-0.5 text-xs text-muted">{meta}</p>}
                  {source.type === "PROFILE" && <ProfileBasis source={source} />}
                </>
              )}
            </li>
          );
        })}
      </ul>
    );
  };
  return (
    // 너비는 바깥 플로팅 카드(이전 근거 창 기본 너비와 같은 400px)가 정하고, 내용이 길면 이 안에서만 스크롤한다.
    <div className="flex min-h-0 flex-col">
      <div ref={scrollRef} className="min-h-0 overflow-y-auto overscroll-contain [scrollbar-width:none] [&::-webkit-scrollbar]:hidden has-[[data-evidence-skeleton]]:overflow-hidden">
      {/* 근거가 확정되면 화면 낭독기에 알린다(스켈레톤이 내용으로 바뀌는 것만으로는 알 수 없다). */}
      <p className="sr-only" aria-live="polite">{settling ? "" : "응답 근거가 준비됐어요."}</p>
      {settling ? (
        <EvidenceSkeleton />
      ) : (
      <div className="space-y-10 p-6">
        <section aria-labelledby="evidence-reliability">
          <h3 id="evidence-reliability" ref={topRef} tabIndex={-1} className="mt-0 mb-3 flex items-center gap-3 text-base font-bold text-green outline-none">
            기록과 일치하는 정도
            <span aria-hidden="true" className="h-px flex-1 bg-line" />
          </h3>
          {reliability != null && (
            <>
              <MatchLevel value={reliability} />

            </>
          )}
          {/* 판정 설명(summary)을 우선 보여 준다. 판정 기능 전에 만든 답변에는 판정이 없다. */}
          <p className="m-0 mt-3 text-[15px] leading-[1.7] text-ink">
            {response.reliability?.summary || "이 답변에는 판정 결과가 없어요."}
          </p>
          {reliability != null && (
            <p className="m-0 mt-2 text-sm text-muted tabular-nums">AI 판정 점수 {reliability}%</p>
          )}

          {(!claims.length || showStage || showUncertainty) && (
            <div className="mt-4 flex flex-wrap gap-2">
              {!claims.length && (
                <Badge tone={response.inferred ? "blue" : ""}>
                  {response.inferred ? "AI 추론" : "기록된 사실"}
                </Badge>
              )}
              {showStage && (
                <Badge tone={response.stage === "INSUFFICIENT" ? "amber" : ""}>
                  {stageLabels[response.stage] ?? response.stage}
                </Badge>
              )}
              {showUncertainty && (
                <Badge tone={uncertaintyLevels[uncertainty.level]?.tone ?? ""}>
                  {uncertaintyLevels[uncertainty.level]?.label ?? uncertainty.level}
                </Badge>
              )}
            </div>
          )}
        </section>

        {uncertainty?.conflicts?.length > 0 && (
          <section aria-label="기록 충돌">
            {/* 불확실성 영역은 없앴지만, 서로 맞지 않는 기록은 판단에 중요해 있을 때만 카드로 남긴다. */}
            {uncertainty.conflicts.map((conflict, index) => (
              <div key={index} className="mt-3 rounded-xl border border-[#f1dcb6] bg-[#fff6e7] p-3.5 text-[15px] leading-[1.7] first:mt-0">
                <strong className="block text-sm text-[#946015]">기록 충돌</strong>
                <p className="mt-1 mb-2">{conflict.note}</p>
                <ul className="m-0 space-y-1 p-0 text-sm text-muted">
                  {conflict.evidenceIds.map((id) => {
                    const source = sources.find((item) => item.id === id);
                    if (source?.type === "MEMBER_INFORMATION" || id === "member-information") return null;
                    return (
                      <li key={id} className="list-none">
                        {source && <span className="font-semibold tabular-nums">출처 {sourceNumber(id)} · </span>}
                        {!source || source.hidden
                          ? "현재 접근 등급으로는 볼 수 없는 기록이에요."
                          : sourceText(source)}
                      </li>
                    );
                  })}
                </ul>
              </div>
            ))}
          </section>
        )}

        {claims.length > 0 && (
          <section aria-labelledby="evidence-claims">
            <div className="mb-3 flex items-center justify-between gap-2">
              <h3 id="evidence-claims" className="m-0 flex flex-1 items-center gap-3 text-base font-bold text-green">
                문장별 판단
                <span aria-hidden="true" className="h-px flex-1 bg-line" />
              </h3>
              {level && <Badge>{level}</Badge>}
            </div>
            {sourceNotices}
            <ol className="m-0 space-y-2 p-0">
              {claims.map((claim, index) => {
                // 종합 신뢰성 판정의 문장별 결과(index는 1부터)
                const judged = response.reliability?.claims?.find(
                  (item) => Number(item.index) === index + 1,
                );
                const verdict = claimVerdicts[judged?.verdict];
                return (
                  <li
                    key={index}
                    ref={(card) => {
                      claimRefs.current[index] = card;
                    }}
                    tabIndex={-1}
                    // 안쪽 여백(포커스 테두리 자리)만큼 바깥 여백을 빼, 글 시작점을 "문장별 판단" 제목과 맞춘다.
                    className={`-mx-3.5 list-none scroll-mt-4 rounded-lg p-3.5 text-[15px] leading-[1.7] ${target?.claim === index ? "outline-2 outline-offset-2 outline-green" : "outline-none"}`}
                  >
                    <div className="mb-1 flex flex-wrap items-center gap-2 text-[12px] text-muted">
                      <Badge tone={claim.type === "INFERENCE" ? "blue" : ""}>
                        {claimTypes[claim.type] ?? claim.type}
                      </Badge>
                      {verdict && <Badge tone={verdict.tone}>{verdict.label}</Badge>}
                      {/* 다른 가능성이 붙은 추론 문장에는 이 판단(1순위 후보)의 비율을 같은 막대로 보여 줘 아래 다른 가능성과 비교하게 한다. */}
                      {index === alternativeHost && <SupportBar value={candidateList[0].probability} />}
                    </div>
                    <p className="m-0">{claim.text}</p>
                    {verdict && claimNotes[index] && (
                      <p className="m-0 mt-1 text-sm text-muted">{claimNotes[index]}</p>
                    )}
                    {claim.relabeled && (
                      <p className="m-0 mt-1 text-sm text-muted">
                        소유자 기록으로 확인되지 않아 추론으로 표시했어요.
                      </p>
                    )}
                    {/* 이 문장이 인용한 출처 원문 */}
                    {sourceList(claim.evidenceIds)}
                    {index === alternativeHost && (
                      <div className="mt-4 border-t border-line pt-3">
                        <h4 className="m-0 text-sm font-bold text-ink">다른 가능성</h4>
                        <p className="m-0 mt-0.5 text-xs text-muted">기록을 다르게 읽으면 이렇게 볼 수도 있어요.</p>
                        {alternativeList(alternatives, claim.evidenceIds ?? [])}
                        {ratioNote}
                      </div>
                    )}
                  </li>
                );
              })}
            </ol>
          </section>
        )}

        {/* 판단 후보를 붙일 추론 문장이 없으면(드묾) 후보 전체를 따로 보여 준다. */}
        {candidateList.length > 0 && alternativeHost < 0 && (
          <section aria-labelledby="evidence-alternatives">
            <h3 id="evidence-alternatives" className="m-0 flex items-center gap-3 text-base font-bold text-green">가능한 판단<span aria-hidden="true" className="h-px flex-1 bg-line" /></h3>
            <p className="m-0 mt-0.5 text-xs text-muted">기록을 읽는 방식에 따라 이렇게 볼 수 있어요.</p>
            {alternativeList(candidateList, [])}
            {ratioNote}
          </section>
        )}

        {/* 문장별 판단이 없는 예전 답변은 인용 출처만 보여 준다. */}
        {claims.length === 0 && sources.length > 0 && (
          <section aria-labelledby="evidence-cited">
            <div className="mb-3 flex items-center justify-between gap-2">
              <h3 id="evidence-cited" className="m-0 flex flex-1 items-center gap-3 text-base font-bold text-green">
                인용 출처
                <span aria-hidden="true" className="h-px flex-1 bg-line" />
              </h3>
              {level && <Badge>{level}</Badge>}
            </div>
            {sourceNotices}
            {sourceList(sources.map((source) => source.id))}
          </section>
        )}

      </div>
      )}
      </div>
    </div>
  );
}
