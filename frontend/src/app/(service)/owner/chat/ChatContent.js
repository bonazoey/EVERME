"use client";

import { createUuid } from "@/common/uuid";

import { Fragment, useContext, useCallback, useEffect, useEffectEvent, useRef, useState } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import { correctOwnerMessage, deleteOwnerMessage, getOwnerConversation, getOwnerMessageAudio, refreshOwnerTopics, regenerateOwnerMessage, stopOwnerMessage, stopOwnerMessageAudio, streamOwnerMessage } from "@/app/apis/conversationApi";
import { useRouter } from "next/navigation";
import { getInitialConversations, useChatSessions } from "@/app/context/ChatSessions";
import {
  cloneErrorMessage,
  getAvailableClones,
} from "@/app/apis/cloneApi";
import {
  createViewerConversation,
  getAnswerEvidence,
  getViewerConversation,
  stopViewerMessage,
  streamViewerMessage,
  viewerConversationTitle,
  viewerErrorMessage,
} from "@/app/apis/viewerApi";
import ChatInput from "./ChatInput";
import { playVerifiedAudio } from "./verifiedAudioPlayback.mjs";
import EvermeMascot from "@/components/EvermeMascot";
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

// 대변인 스트림의 진행 단계(status 이벤트)를 대기 문구로 바꾼다.
const viewerProgressLabels = {
  searching: "기록을 찾고 있어요",
  thinking: "답변을 생각하고 있어요",
  viewer_history: "이전 대화를 찾아보고 있어요",
  memory: "기억을 더 찾아보고 있어요",
  profile: "성향 분석을 확인하고 있어요",
  checking: "근거를 확인하고 있어요",
};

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

const uncertaintyLevels = {
  CERTAIN: { label: "확실", tone: "" },
  MODERATE: { label: "일부 불확실", tone: "amber" },
  UNCERTAIN: { label: "불확실", tone: "amber" },
};

const uncertaintyReasons = {
  INSUFFICIENT_EVIDENCE: "질문에 대한 기록이 부족해요.",
  CONFLICTING_RECORDS: "서로 맞지 않는 기록이 있어요.",
  INFERENCE_ONLY: "기록 없이 추론으로만 답했어요.",
  PARTIAL_INFERENCE: "일부 내용은 기록이 아닌 추론이에요.",
  OUTDATED_RECORD: "오래된 기록이라 지금과 다를 수 있어요.",
};

// 응답 근거 패널의 출처 번호(1부터)를 출처 ID로 찾는다.
function sourceNumbers(response, ids) {
  const sources = response.provenance?.sources ?? [];
  return (ids ?? [])
    .map((id) => sources.findIndex((source) => source.id === id) + 1)
    .filter((number) => number > 0);
}

// 답변 위의 배지: 불확실성 단계(문장 단위 답변) 또는 예전 답변의 사실·추론 배지를 표시한다.
function AnswerBadges({ response }) {
  const uncertainty = uncertaintyLevels[response.uncertainty?.level];
  return (
    <p className="flex flex-wrap gap-2">
      {response.stage === "INSUFFICIENT" && <Badge tone="amber">근거 부족</Badge>}
      {uncertainty ? (
        response.stage !== "INSUFFICIENT" && (
          <Badge tone={uncertainty.tone}>{uncertainty.label}</Badge>
        )
      ) : response.stage !== "INSUFFICIENT" && (
        <Badge tone={response.inferred ? "blue" : ""}>
          {response.inferred ? "AI 추론" : "기록된 사실"}
        </Badge>
      )}
    </p>
  );
}

// 답변 본문: 문장마다 사실·추론·안내를 구분하고 근거 출처 번호를 붙인다. 문장 정보가 없는 예전 답변은 원문만 표시한다.
function AnswerText({ response }) {
  const claims = response.claims;
  if (!Array.isArray(claims) || !claims.length) {
    return <p className="whitespace-pre-wrap">{response.answer}</p>;
  }
  const hasFact = claims.some((claim) => claim.type === "FACT");
  const hasInference = claims.some((claim) => claim.type === "INFERENCE");
  return (
    <>
      <p className="whitespace-pre-wrap">
        {claims.map((claim, index) => {
          const numbers = sourceNumbers(response, claim.evidenceIds);
          return (
            <Fragment key={index}>
              {index > 0 && " "}
              <span
                title={claimTypes[claim.type]}
                className={
                  claim.type === "INFERENCE"
                    ? "rounded-[4px] bg-[#edf2ff] px-1 text-[#3d5a94] [box-decoration-break:clone]"
                    : claim.type === "NOTE"
                      ? "text-muted"
                      : ""
                }
              >
                {claim.text}
                {claim.type === "INFERENCE" && <span className="sr-only"> (AI 추론)</span>}
              </span>
              {claim.type !== "NOTE" && numbers.length > 0 && (
                <sup className="ml-0.5 text-[10px] text-muted">[{numbers.join(",")}]</sup>
              )}
            </Fragment>
          );
        })}
      </p>
      {hasInference && (
        <small className="flex flex-wrap gap-x-3 text-[12px] text-muted" aria-hidden="true">
          {hasFact && <span>일반 글씨: 기록된 사실</span>}
          <span>
            <span className="rounded-[4px] bg-[#edf2ff] px-1 text-[#3d5a94]">파란 배경</span>: AI 추론
          </span>
        </small>
      )}
      {response.uncertainty?.note && (
        <small className="block text-[12px] text-muted">{response.uncertainty.note}</small>
      )}
    </>
  );
}

// 대화 이력의 질문·응답 쌍을 화면 대화 형식으로 바꾼다.
function toViewerTurns(history) {
  return (history?.messages ?? []).map((item) => ({
    user: item.question,
    // 다시 연 답변에는 출처 원문이 없으므로 근거 패널이 messageId로 원문을 다시 조회한다.
    response: item.response ? { ...item.response, messageId: item.messageId } : null,
  }));
}

export default function ChatContent({
  viewer = false,
  conversationId,
  initialEmpty = false,
  owner = "김영희",
  ownerEmail: requestedOwnerEmail,
  level: ownerLevel = "L2 개인",
}) {
  const base = viewer ? "/viewer/chat" : "/owner/chat";
  const router = useRouter();
  const { jwt, authRevision } = useContext(AuthContext);
  const authenticated = Boolean(jwt);
  const currentToken = useEffectEvent(() => jwt);
  const [sending, setSending] = useState(false);
  const [voiceActive, setVoiceActive] = useState(false);
  const [loading, setLoading] = useState(!viewer && /^\d+$/.test(conversationId ?? ""));
  const [error, setError] = useState("");
  const requestRef = useRef(false);
  const streamRef = useRef(null);
  useEffect(() => () => {
    const active = streamRef.current;
    if (!active) return;
    active.controller.abort();
    void stopOwnerMessage(currentToken(), active.requestId).catch(() => {});
  }, [authenticated, authRevision]);
  const audioRef = useRef(null);
  const audioStoppingRef = useRef(Promise.resolve());
  const warmingAudioRef = useRef(new Map());
  const [audioMessageId, setAudioMessageId] = useState(null);
  const sessionIdRef = useRef(null);
  useEffect(() => () => {
    const active = audioRef.current;
    if (active) {
      active.controller.abort();
      active.player?.pause();
      if (active.url) URL.revokeObjectURL(active.url);
    }
  }, []);
  const serverConversation = !viewer && /^\d+$/.test(conversationId ?? "");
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
  const level = viewer ? (clone?.accessLabel ?? "") : ownerLevel;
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
  const [viewerLoading, setViewerLoading] = useState(
    viewer && Boolean(backendConversation),
  );
  const [viewerLoadError, setViewerLoadError] = useState("");
  // 지금 등급보다 높은 등급으로 받은 답변이 있는 이전 대화는 읽기만 할 수 있다(서버가 continuable=false로 알려 줌).
  const [viewerContinuable, setViewerContinuable] = useState(true);
  const [evidenceTurn, setEvidenceTurn] = useState(null);
  // 대화 중 권한이 철회·만료되면(403) 대화 내용과 입력창을 숨기고 이용 가능 클론으로 안내한다.
  function blockIfRevoked(error) {
    if (error?.response?.status !== 403) return;
    setEvidenceTurn(null);
    setCloneError("이 클론을 이용할 권한이 없어졌어요. 초대한 분이 권한을 거두었을 수 있어요.");
  }
  const empty = viewer
    ? !viewerBlocked &&
      viewerTurns.length === 0 &&
      !viewerLoading &&
      !viewerLoadError
    : !message && !sentTurns.length && !serverConversation;

  useEffect(() => {
    if (!viewer || !backendConversation) return;
    let cancelled = false;
    getViewerConversation(backendConversation)
      .then(({ data }) => {
        if (cancelled) return;
        setViewerTurns(toViewerTurns(data));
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
  const turns = viewer ? viewerTurns : sentTurns;
  // 대변인 질문은 스트림으로 보낸다. 음성 세션은 시작할 때 받은 함수를 계속 쓰므로,
  // 대화 ID·진행 중 요청·대화 상대는 렌더링 시점 값이 아니라 ref로 읽고 대화 턴은 요청 ID(key)로 갱신한다.
  const viewerSessionIdRef = useRef(backendConversation);
  const viewerStreamRef = useRef(null);
  const viewerTargetRef = useRef({ ownerEmail, clone });
  useEffect(() => {
    viewerTargetRef.current = { ownerEmail, clone };
  }, [ownerEmail, clone]);
  useEffect(() => () => {
    const active = viewerStreamRef.current;
    if (!active) return;
    active.controller.abort();
    void stopViewerMessage(currentToken(), active.requestId).catch(() => {});
  }, [authenticated, authRevision]);
  const viewerPending = viewerTurns.some((turn) => turn.pending);
  function updateViewerTurn(key, values) {
    setViewerTurns((previous) =>
      previous.map((turn) => (turn.key === key ? { ...turn, ...values } : turn)),
    );
  }
  // 질문을 보내고 검증·저장된 답변을 기다린다. 음성 턴이면 답변 음성을 요청할 대화·답변 ID를 돌려준다.
  // 중지(끼어들기)하면 서버가 저장 전에 멈추므로 화면에서도 그 질문을 지운다.
  async function sendViewer(text, { voice = false } = {}) {
    if (viewerStreamRef.current) return null;
    const requestId = crypto.randomUUID();
    const active = { controller: new AbortController(), requestId };
    viewerStreamRef.current = active;
    setViewerTurns((previous) => [...previous, { key: requestId, user: text, pending: true }]);
    try {
      const target = viewerTargetRef.current;
      if (!target.ownerEmail || !target.clone) throw new Error("대화할 AI 클론을 확인하지 못했어요.");
      let sessionId = viewerSessionIdRef.current;
      if (!sessionId) {
        const { data } = await createViewerConversation(target.ownerEmail);
        sessionId = data.sessionId;
        viewerSessionIdRef.current = sessionId;
        setViewerSessionId(sessionId);
        completeConversation(mode, text, sessionId, base, viewerConversationTitle(target.clone.ownerName, text));
        // 페이지를 다시 마운트하지 않고 주소에만 대화 ID를 남겨 응답 대기 상태를 유지한다.
        const params = new URLSearchParams(window.location.search);
        params.set("conversation", sessionId);
        window.history.replaceState(null, "", `${base}?${params}`);
      }
      const data = await streamViewerMessage(jwt, sessionId, text, requestId, active.controller.signal,
        (stage) => updateViewerTurn(requestId, { status: stage }));
      if (!data) {
        setViewerTurns((previous) => previous.filter((turn) => turn.key !== requestId));
        return null;
      }
      updateViewerTurn(requestId, { pending: false, status: null, response: data });
      return voice ? { text: data.answer, conversationId: sessionId, messageId: data.messageId } : data;
    } catch (error) {
      blockIfRevoked(error);
      updateViewerTurn(requestId, {
        pending: false,
        status: null,
        error: error.response || error.request
          ? viewerErrorMessage(error)
          : error.message,
      });
      return null;
    } finally {
      if (viewerStreamRef.current === active) viewerStreamRef.current = null;
    }
  }
  // 진행 중인 대변인 질문을 멈춘다(중지 버튼·음성 끼어들기). 서버가 저장을 시작하기 전이면 질문·답변이 저장되지 않는다.
  function stopViewerResponse() {
    const active = viewerStreamRef.current;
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
          id: turn.id, user: turn.user_text, assistant: turn.assistant_text,
        })));
        setOpeningQuestion(data.openingQuestion ?? null);
        completeConversation(mode, data.turns[0]?.user_text ?? "", String(data.id), base, data.topic);
      })
      .catch((failure) => {
        if (!controller.signal.aborted) setError(failure.response?.data?.message ?? "대화를 불러오지 못했습니다. 새로고침해 주세요.");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [serverConversation, conversationId, authenticated, authRevision, completeConversation, mode, base]);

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

  async function send(text, { voice = false } = {}) {
    if (viewer) {
      // 음성 턴은 답변 음성을 요청해야 해서 끝까지 기다린다. 글 입력은 바로 입력창을 비운다.
      if (voice) return sendViewer(text, { voice: true });
      void sendViewer(text);
      return true;
    }
    if (editing) return false;
    if (requestRef.current || loading) return false;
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
      setError("");
      try {
        setMessage(text);
        if (sentTurns.length === 0) setOpeningQuestion(selectedQuestion);
        setSentTurns((previous) => [...previous, { user: text, assistant: "" }]);
        const data = await streamOwnerMessage(jwt, sessionIdRef.current ?? (serverConversation ? conversationId : null), text,
          selectedQuestion, requestId, controller.signal,
          (delta) => {
            if (controller.signal.aborted) return;
            setSentTurns((previous) => previous.map((turn, index) =>
              index === previous.length - 1 ? { ...turn, assistant: turn.assistant + delta } : turn));
          }, voice);
        if (!data) {
          setSentTurns((previous) => previous.slice(0, -1));
          setMessage("");
          setError("");
          return false;
        }
        sessionIdRef.current = String(data.id);
        setSentTurns(data.turns.map((turn) => ({
          id: turn.id, user: turn.user_text, assistant: turn.assistant_text,
        })));
        setMessage(text);
        setSelectedQuestion(null);
        completeConversation(mode, text, String(data.id), base, data.topic);
        if (!serverConversation && !voice) {
          const id = String(data.id);
          router.replace(base + "?conversation=" + encodeURIComponent(id));
        }
        const lastTurn = data.turns.at(-1);
        return voice ? { text: lastTurn?.assistant_text, conversationId: data.id, messageId: lastTurn?.id,
          initialAudio: data.initialAudio } : true;
      } catch (failure) {
        setSentTurns((previous) => previous.slice(0, -1));
        setMessage("");
        setError(controller.signal.aborted || failure?.name === "AbortError"
          ? "" : failure.message ?? "메시지를 보내지 못했습니다. 다시 시도해 주세요.");
        return false;
      } finally {
        streamRef.current = null;
        requestRef.current = false;
        setSending(false);
      }
    }
  }
  function stopResponse() {
    const activeStream = streamRef.current;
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
    active.player?.pause();
    if (active.url) URL.revokeObjectURL(active.url);
    setAudioMessageId(null);
    audioStoppingRef.current = stopOwnerMessageAudio(jwt, active.conversationId, active.messageId).catch(() => {});
  }
  function warmAudio(messageId) {
    const id = sessionIdRef.current ?? conversationId;
    if (!jwt || !id || !messageId || voiceActive) return;
    const cacheKey = `${id}:${messageId}`;
    const now = Date.now();
    const warmedAt = warmingAudioRef.current.get(cacheKey);
    if (warmedAt && now - warmedAt < 110000) return;
    warmingAudioRef.current.set(cacheKey, now);
    if (warmingAudioRef.current.size > 32) {
      warmingAudioRef.current.delete(warmingAudioRef.current.keys().next().value);
    }
    // 재생은 클릭할 때만 시작한다. 요청 결과는 서버의 짧은 검증 음성 캐시에 남긴다.
    void getOwnerMessageAudio(jwt, id, messageId, undefined, 0).catch(() => {
      if (warmingAudioRef.current.get(cacheKey) === now) warmingAudioRef.current.delete(cacheKey);
    });
  }
  async function playAudio(messageId) {
    if (audioRef.current?.messageId === messageId) { stopAudio(); return; }
    stopAudio();
    const id = sessionIdRef.current ?? conversationId;
    if (!jwt || !id || !messageId) return;
    const active = { conversationId: id, messageId, controller: new AbortController(), player: null, url: null };
    audioRef.current = active;
    setAudioMessageId(messageId);
    setError("");
    try {
      active.player = new Audio();
      const clickedAt = performance.now();
      let playbackMeasured = false;
      await playVerifiedAudio({ audio: active.player, signal: active.controller.signal,
        onPlaying: () => {
          if (playbackMeasured) return;
          playbackMeasured = true;
          console.info("owner_audio_playback", { messageId, clickToPlaybackMs: Math.round(performance.now() - clickedAt) });
        },
        load: async (segment, signal) => {
          await audioStoppingRef.current;
          if (signal.aborted) throw new DOMException("Aborted", "AbortError");
          const response = await getOwnerMessageAudio(jwt, id, messageId, signal, segment);
          return { blob: response.data, segmentCount: Number(response.headers["x-audio-segments"] ?? 1) };
        },
      });
      if (audioRef.current === active) { audioRef.current = null; setAudioMessageId(null); }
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
    if (!jwt || !id || !turn?.id || editing || sending) return;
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
  async function regenerateTurn(index) {
    const turn = sentTurns[index];
    const id = sessionIdRef.current ?? conversationId;
    if (viewer || !jwt || !id || !turn?.id || editing || sending) return;
    setEditing(true);
    setRegeneratingTurn(turn.id);
    setError("");
    setAnswerFeedback((previous) => ({ ...previous, [index]: "답변을 다시 작성하고 있어요…" }));
    try {
      stopAudio();
      const { data } = await regenerateOwnerMessage(jwt, id, turn.id);
      setSentTurns(data.turns.map((item) => ({
        id: item.id, user: item.user_text, assistant: item.assistant_text,
      })));
      setAnswerFeedback((previous) => ({ ...previous, [index]: "답변을 다시 작성했어요." }));
    } catch (failure) {
      setAnswerFeedback((previous) => ({ ...previous,
        [index]: failure.response?.data?.message ?? "답변을 다시 작성하지 못했습니다. 다시 시도해 주세요.",
      }));
    } finally {
      setRegeneratingTurn(null);
      setEditing(false);
    }
  }
  async function saveCorrection(event) {
    event.preventDefault();
    const text = correction.trim();
    const turn = sentTurns[correctingTurn];
    const id = sessionIdRef.current ?? conversationId;
    if (!text || !jwt || !id || !turn?.id || editing || sending) return;
    setEditing(true);
    setError("");
    try {
      stopAudio();
      const { data } = await correctOwnerMessage(jwt, id, turn.id, text);
      setSentTurns(data.turns.map((item) => ({
        id: item.id, user: item.user_text, assistant: item.assistant_text,
      })));
      setAnswerFeedback({});
      closeModal();
    } catch (failure) {
      setError(failure.response?.data?.message ?? "발언을 정정하지 못했습니다.");
    } finally {
      setEditing(false);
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
    <div className="flex h-full min-h-0">
      <div
        data-chat-scroll={empty ? "" : undefined}
        className={`flex h-full min-h-0 min-w-0 flex-1 flex-col ${empty ? "overflow-y-auto overscroll-contain" : ""}`}
      >
        {viewer && (
          <header className="shrink-0 p-[22px_28px] [border-bottom:1px_solid_var(--line)] [&_h2]:mb-3 [&_p]:text-[14px] [&_p]:mb-0 [&_h2_.ui-badge]:ml-3 [&_h2_.ui-badge]:[vertical-align:middle] [@media(max-width:_760px)]:p-5 [@media(max-width:_760px)]:[&_h2]:text-[18px]">
            <h2>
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
          className={`px-7 pt-6 [@media(max-width:_760px)]:px-5 [@media(max-width:_760px)]:pt-5 ${empty ? "mt-auto shrink-0 pb-1" : "min-h-0 flex-1 overflow-y-auto overscroll-contain pb-6 focus-visible:-outline-offset-2 [@media(max-width:_760px)]:pb-5 [@media(min-width:_1600px)]:pt-8"}`}
        >
          {empty ? (
            !viewer ? (
                <article aria-label="AI 추천 질문" className="mx-auto flex w-full max-w-200 flex-col items-start gap-3 py-4 pl-16 leading-[1.8] [@media(max-width:_760px)]:pl-12">
                    <div className="flex items-center gap-2">
                        <span aria-hidden="true" className="size-6 shrink-0 rounded-full bg-green-light p-0.5">
                            <EvermeMascot animated={false} />
                        </span>
                        <span className="text-xs font-medium text-muted">EVERME</span>
                        {!questionSkipped && !topicsLoading && !topicsError && (
                            <strong className="text-sm font-bold text-green">나의 {featuredQuestion.label}</strong>
                        )}
                    </div>
                    <div aria-live="polite" aria-atomic="true" className="w-full">
                        {questionSkipped ? <>
                            <p className="m-0">나누고 싶은 이야기를 편하게 들려주세요.</p>
                            <Button variant="secondary" className="mt-4 [&.ui-button]:h-8 [&.ui-button]:w-40 [&.ui-button]:min-h-8 [&.ui-button]:rounded-full [&.ui-button]:px-3 [&.ui-button]:py-1 [&.ui-button]:text-xs [&.ui-button]:font-medium" onClick={() => {
                                setQuestionSkipped(false);
                                setSelectedQuestion(topicsLoading || topicsError ? null : featuredQuestion.text);
                            }}><Icon name="chat" size={14} />질문으로 시작하기</Button>
                        </> : topicsLoading ? <p role="status" className="m-0 text-muted">이야기 시작 질문을 불러오고 있어요…</p>
                            : topicsError ? <div>
                                <p className="m-0 text-muted">질문을 불러오지 못했어요. 직접 이야기를 시작해도 좋아요.</p>
                                <Button variant="secondary" className="mt-2 [&.ui-button]:min-h-8 [&.ui-button]:rounded-full [&.ui-button]:px-3 [&.ui-button]:py-1 [&.ui-button]:text-xs [&.ui-button]:font-medium" onClick={() => setTopicsRetry((current) => current + 1)}>다시 시도</Button>
                            </div> : <>
                                <div>
                                    <p className="mb-0 mt-2 font-normal">{featuredQuestion.text}</p>
                                </div>
                                <div className="mt-4 flex items-center gap-2 [&_.ui-button]:min-h-8 [&_.ui-button]:rounded-full [&_.ui-button]:px-3 [&_.ui-button]:py-1 [&_.ui-button]:text-xs [&_.ui-button]:font-medium">
                                    <Button variant="secondary" className="[&.ui-button]:h-8 [&.ui-button]:w-40" onClick={() => {
                                        setSelectedQuestion(null);
                                        setQuestionSkipped(true);
                                    }}><Icon name="chat" size={14} />자유롭게 이야기하기</Button>
                                    <Button variant="secondary" onClick={() => moveQuestion(1)}>
                                        다음 질문<Icon name="arrow-right" size={14} />
                                    </Button>
                                </div>
                            </>}
                    </div>
                </article>
            ) : <div className="mx-auto w-full max-w-200 text-center">
              <span
                className="mx-auto mb-5 inline-flex size-24 items-center justify-center rounded-full bg-green-light p-3 [@media(max-width:_760px)]:mb-3 [@media(max-width:_760px)]:size-18"
                aria-hidden="true"
              >
                <EvermeMascot animated={false} thinking />
              </span>
              <h1 className="mb-2 text-[clamp(22px,3vw,34px)] font-bold leading-tight tracking-tight text-balance">
                {viewer
                  ? `${ownerName}님에 대해 무엇이 궁금하세요?`
                  : "오늘은 어떤 이야기를 나눠볼까요?"}
              </h1>
              <p className="m-0 text-muted">
                {viewer
                  ? "AI 대변인이 공유된 이야기와 기억을 바탕으로 답해요."
                  : "오늘의 일상부터 오래 간직한 기억까지, 편하게 이야기해 주세요."}
              </p>
                {<div className="mx-auto mt-5 flex max-w-200 flex-col items-center gap-2">
                  <div className="flex flex-wrap justify-center gap-2">
                    {questionSets[0].map((topic) => (
                      <button
                        key={topic}
                        type="button"
                        className="min-h-11 rounded-full border border-line bg-surface px-4 py-2 text-[14px] text-green hover:bg-green-light"
                        onClick={() => send(topic)}
                      >
                        {topic}
                      </button>
                    ))}
                  </div>
                </div>}
            </div>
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
                {!viewer && openingQuestion && (
                    <article aria-label="AI 추천 질문" className="relative flex flex-col items-start gap-3 pl-16 leading-[1.8] [@media(max-width:_760px)]:pl-12">
                        {turns.length === 0 && (
                            <div aria-hidden="true" className="absolute left-0 top-5 size-14 rounded-full bg-green-light p-0.5 [@media(max-width:_760px)]:size-10">
                                <EvermeMascot animated={false} />
                            </div>
                        )}
                        <span className="text-xs font-medium text-muted">EVERME</span>
                        <p className="m-0 whitespace-pre-wrap break-words">{openingQuestion}</p>
                    </article>
                )}
              {turns.map((turn, index) => (
                <Fragment key={index}>
                    <article
                      className="group/message ml-auto flex w-fit max-w-[85%] flex-col items-end gap-1 [@media(max-width:_760px)]:max-w-[95%]"
                      aria-label="내 메시지"
                    >
                      <p className="m-0 rounded-[20px] bg-green-light px-5 py-3 leading-[1.8] whitespace-pre-wrap break-words [overflow-wrap:anywhere]">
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
                            disabled={editing || sending || voiceActive}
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
                        <EvermeMascot animated={false} />
                      </div>
                    )}
                    <span className="block text-[12px] font-medium text-muted">
                      {viewer ? `${ownerName}님의 AI 대변인` : "EVERME"}
                    </span>
                    <div data-answer className="max-w-full space-y-4">
                      {viewer ? (
                        turn.pending ? (
                          <p role="status" className="text-muted">
                            {viewerProgressLabels[turn.status] ?? "답변을 준비하고 있어요"}
                          </p>
                        ) : turn.error || !turn.response ? (
                          <p role="alert" className="text-muted">
                            {turn.error ?? "저장된 답변이 없어요."}
                          </p>
                        ) : turn.response.hidden ? (
                          <p className="text-muted">
                            현재 접근 범위로는 볼 수 없는 답변이에요.
                          </p>
                        ) : (
                          <>
                            <AnswerBadges response={turn.response} />
                            <AnswerText response={turn.response} />
                            <button
                              type="button"
                              className="block text-[12px] text-muted hover:text-green"
                              aria-expanded={evidenceTurn === index}
                              aria-controls="answer-evidence"
                              onClick={() =>
                                setEvidenceTurn((current) =>
                                  current === index ? null : index,
                                )
                              }
                            >
                              응답 근거 보기 →
                            </button>
                            {turn.response.inferred && (
                              <small className="block text-muted">
                                AI 추론은 현재의 생각이나 확정된 의사가 아닙니다.
                              </small>
                            )}
                          </>
                        )
                      ) : (
                        !turn.assistant && sending && index === turns.length - 1 ? (
                          <p role="status" className="text-muted">답변을 준비하고 있어요</p>
                        ) : (
                        <>
                          <p>
                            {turn.assistant ??
                              "가족과 함께한 따뜻한 시간이었겠어요. 오늘 저녁에서 가장 기억에 남는 순간은 무엇인가요?"}
                          </p>
                        </>
                        )
                      )}
                    </div>
                    <div className="-mt-2 flex items-center gap-1 text-muted opacity-0 pointer-events-none group-hover/message:opacity-100 group-hover/message:pointer-events-auto group-focus-within/message:opacity-100 group-focus-within/message:pointer-events-auto [@media(hover:none)]:opacity-100 [@media(hover:none)]:pointer-events-auto">
                      {!viewer && turn.id && turn.assistant && <button type="button"
                        className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
                        aria-label={audioMessageId === turn.id ? "음성 중단" : "답변 음성 재생"}
                        title={audioMessageId === turn.id ? "음성 중단" : "답변 음성 재생"}
                        disabled={voiceActive}
                        onPointerEnter={() => warmAudio(turn.id)}
                        onFocus={() => warmAudio(turn.id)}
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
                      {!viewer && turn.id && turn.assistant && <button
                        type="button"
                        className="inline-flex size-8 items-center justify-center rounded-lg hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green disabled:opacity-50"
                        aria-label="답변 새로고침"
                        title="답변 새로고침"
                        aria-busy={regeneratingTurn === turn.id}
                        disabled={editing || sending || voiceActive}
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
        <div className={`relative shrink-0 bg-white p-[8px_28px_16px] [&_>_small]:block [&_>_small]:text-center [@media(max-width:_760px)]:p-[8px_20px_20px] [@media(max-width:_760px)]:[&_>_small]:text-[10px] ${empty ? "mb-auto" : ""}`}>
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
              onVoiceTurn={viewer ? undefined : (text) => send(text, { voice: true })}
              onVoiceStart={() => { stopAudio(); setVoiceActive(true); }}
              onVoiceEnd={() => { setVoiceActive(false); }}
              generating={viewer ? viewerPending : sending} disabled={loading || editing} />
          )}
          <small className="ui-muted text-muted">
            {viewer
              ? "AI 답변은 참고용이며, 본인의 의사결정이나 동의를 대신하지 않습니다."
              : "AI가 잘못 이해할 수 있어요. 나의 발언은 언제든 정정할 수 있어요."}
          </small>
        </div>
      </div>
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
      {viewer && !empty && turns[evidenceTurn]?.response && (
        <EvidencePanel
          key={turns[evidenceTurn].response.messageId ?? evidenceTurn}
          response={turns[evidenceTurn].response}
          conversationId={viewerSessionId}
          level={level}
          onClose={() => setEvidenceTurn(null)}
        />
      )}
    </div>
  );
}

// 인용 출처의 평균 관련도(벡터 유사도)를 응답 신뢰도로 사용한다.
// 관련도 점수가 있는 출처가 없거나 근거 부족 답변이면 계산하지 않는다.
function reliabilityOf(response) {
  const sources = response.provenance?.sources ?? [];
  const scores = sources
    .map((source) => source.similarity)
    .filter((score) => typeof score === "number");
  if (response.stage === "INSUFFICIENT" || !scores.length) return null;
  const average = scores.reduce((sum, score) => sum + score, 0) / scores.length;
  return Math.round(Math.min(Math.max(average, 0), 1) * 100);
}

function ReliabilityDonut({ value }) {
  const radius = 52;
  const circumference = 2 * Math.PI * radius;
  const length = ((value ?? 0) / 100) * circumference;
  return (
    <div className="relative mx-auto size-40">
      <svg viewBox="0 0 128 128" className="size-full -rotate-90" aria-hidden="true">
        <circle cx="64" cy="64" r={radius} fill="none" stroke="var(--line)" strokeWidth="14" />
        {value != null && (
          <circle
            cx="64"
            cy="64"
            r={radius}
            fill="none"
            stroke="var(--green)"
            strokeWidth="14"
            strokeLinecap={value > 0 && value < 100 ? "round" : "butt"}
            strokeDasharray={`${length} ${circumference - length}`}
          />
        )}
      </svg>
      <div className="absolute inset-0 flex flex-col items-center justify-center">
        <strong className="text-[30px] leading-none text-ink">
          {value == null ? "—" : `${value}%`}
        </strong>
        <span className="mt-1 text-[12px] text-muted">출처 관련도</span>
      </div>
    </div>
  );
}

function EvidencePanel({ response, conversationId, level, onClose }) {
  // FR-069: 출처 원문은 서버가 현재 접근 등급으로 다시 확인한 결과를 쓴다. 저장된 출처와 ID로 합친다.
  const canFetch = Boolean(conversationId && response.messageId);
  const [evidence, setEvidence] = useState({ loading: canFetch, error: "", sources: [] });
  useEffect(() => {
    if (!canFetch) return;
    let cancelled = false;
    getAnswerEvidence(conversationId, response.messageId)
      .then(({ data }) => {
        if (!cancelled) setEvidence({ loading: false, error: "", sources: data.sources ?? [] });
      })
      .catch((error) => {
        if (!cancelled) {
          setEvidence({ loading: false, error: viewerErrorMessage(error), sources: [] });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [canFetch, conversationId, response.messageId]);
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
  const claims = Array.isArray(response.claims) ? response.claims : [];
  const claimCounts = claims.reduce((counts, claim) => {
    counts[claim.type] = (counts[claim.type] ?? 0) + 1;
    return counts;
  }, {});
  const uncertainty = response.uncertainty;
  const typeCounts = sources.reduce((counts, source) => {
    const label = stageLabels[source.type] ?? source.type ?? "기타";
    counts[label] = (counts[label] ?? 0) + 1;
    return counts;
  }, {});
  return (
    <aside
      id="answer-evidence"
      aria-label="응답 근거"
      className="flex h-full w-[300px] shrink-0 flex-col overflow-y-auto overscroll-contain bg-white [border-left:1px_solid_var(--line)] [@media(max-width:_1100px)]:fixed [@media(max-width:_1100px)]:inset-y-0 [@media(max-width:_1100px)]:right-0 [@media(max-width:_1100px)]:z-50 [@media(max-width:_1100px)]:max-w-full [@media(max-width:_1100px)]:shadow-[0_20px_70px_#17212b30]"
    >
      <header className="flex items-center justify-between gap-3 p-[22px_24px] [border-bottom:1px_solid_var(--line)]">
        <h2 className="m-0 text-[18px]">응답 근거</h2>
        <button
          type="button"
          className="inline-flex size-9 items-center justify-center rounded-lg text-[22px] leading-none text-muted hover:bg-green-light hover:text-green focus-visible:outline-2 focus-visible:outline-green"
          onClick={onClose}
          aria-label="응답 근거 닫기"
        >
          ×
        </button>
      </header>
      <div className="space-y-7 p-6">
        <section aria-labelledby="evidence-reliability">
          <h3 id="evidence-reliability" className="mb-4 text-[14px] font-bold text-green">
            신뢰성
          </h3>
          <ReliabilityDonut value={reliability} />
          <p className="mt-4 mb-0 text-center text-[12px] leading-[1.6] text-muted">
            {reliability == null
              ? "관련도 점수가 있는 출처가 없어 신뢰도를 계산하지 않았어요."
              : "인용한 출처의 평균 관련도로 계산했어요."}
          </p>
          <div className="mt-4 flex flex-wrap justify-center gap-2">
            {claims.length ? (
              <>
                {claimCounts.FACT > 0 && <Badge>사실 {claimCounts.FACT}문장</Badge>}
                {claimCounts.INFERENCE > 0 && (
                  <Badge tone="blue">추론 {claimCounts.INFERENCE}문장</Badge>
                )}
              </>
            ) : (
              <Badge tone={response.inferred ? "blue" : ""}>
                {response.inferred ? "AI 추론" : "기록된 사실"}
              </Badge>
            )}
            <Badge tone={response.stage === "INSUFFICIENT" ? "amber" : ""}>
              {stageLabels[response.stage] ?? response.stage}
            </Badge>
          </div>
        </section>

        {uncertainty && (
          <section aria-labelledby="evidence-uncertainty">
            <div className="mb-3 flex items-center justify-between gap-2">
              <h3 id="evidence-uncertainty" className="m-0 text-[14px] font-bold text-green">
                불확실성
              </h3>
              <Badge tone={uncertaintyLevels[uncertainty.level]?.tone ?? ""}>
                {uncertaintyLevels[uncertainty.level]?.label ?? uncertainty.level}
              </Badge>
            </div>
            {uncertainty.note && (
              <p className="m-0 mb-2 text-[13px] leading-[1.7]">{uncertainty.note}</p>
            )}
            {uncertainty.reasons?.length ? (
              <ul className="m-0 list-disc space-y-1 pl-5 text-[13px] text-muted">
                {uncertainty.reasons.map((reason) => (
                  <li key={reason}>{uncertaintyReasons[reason] ?? reason}</li>
                ))}
              </ul>
            ) : (
              <p className="m-0 text-[13px] text-muted">모든 문장이 기록으로 확인됐어요.</p>
            )}
            {uncertainty.conflicts?.map((conflict, index) => (
              <div key={index} className="mt-3 rounded-xl border border-[#f1dcb6] bg-[#fff6e7] p-3 text-[13px]">
                <strong className="block text-[12px] text-[#946015]">기록 충돌</strong>
                <p className="mt-1 mb-2">{conflict.note}</p>
                <ul className="m-0 space-y-1 p-0 text-[12px] text-muted">
                  {conflict.evidenceIds.map((id) => {
                    const number = sourceNumbers(response, [id])[0];
                    const source = sources.find((item) => item.id === id);
                    return (
                      <li key={id} className="list-none">
                        {number ? `[${number}] ` : ""}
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
            <h3 id="evidence-claims" className="mb-3 text-[14px] font-bold text-green">
              문장별 판단
            </h3>
            <ol className="m-0 space-y-2 p-0">
              {claims.map((claim, index) => {
                const numbers = sourceNumbers(response, claim.evidenceIds);
                return (
                  <li key={index} className="list-none rounded-lg bg-surface p-3 text-[13px] leading-[1.7]">
                    <div className="mb-1 flex flex-wrap items-center gap-2 text-[12px] text-muted">
                      <Badge tone={claim.type === "INFERENCE" ? "blue" : ""}>
                        {claimTypes[claim.type] ?? claim.type}
                      </Badge>
                      {numbers.length > 0 && <span>출처 {numbers.join(", ")}</span>}
                    </div>
                    <p className="m-0">{claim.text}</p>
                    {claim.relabeled && (
                      <p className="m-0 mt-1 text-[12px] text-muted">
                        소유자 기록으로 확인되지 않아 추론으로 표시했어요.
                      </p>
                    )}
                  </li>
                );
              })}
            </ol>
          </section>
        )}

        <section aria-labelledby="evidence-reasons">
          <h3 id="evidence-reasons" className="mb-3 text-[14px] font-bold text-green">
            추론 근거
          </h3>
          <p className="m-0 whitespace-pre-line rounded-lg bg-surface p-3 text-[13px] leading-[1.7]">
            {response.reason || "판단 근거가 기록되지 않았어요."}
          </p>
          {response.accessLevel && (
            <p className="m-0 mt-2 text-[12px] text-muted">
              L{response.accessLevel} 이하 등급으로 분류된 자료만 근거로 사용했어요.
            </p>
          )}
          {Object.keys(typeCounts).length > 0 && (
            <ul className="mt-3 space-y-1 text-[12px] text-muted">
              {Object.entries(typeCounts).map(([label, count]) => (
                <li key={label} className="flex justify-between">
                  <span>{label}</span>
                  <span className="font-semibold">{count}건</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section aria-labelledby="evidence-sources">
          <div className="mb-3 flex items-center justify-between gap-2">
            <h3 id="evidence-sources" className="m-0 text-[14px] font-bold text-green">
              출처
            </h3>
            <Badge>{level}</Badge>
          </div>
          {evidence.error && (
            <p role="alert" className="m-0 mb-3 text-[12px] text-muted">
              원문을 다시 확인하지 못했어요. {evidence.error}
            </p>
          )}
          {hiddenCount > 0 && (
            <p className="m-0 mb-3 text-[12px] text-muted">
              현재 접근 등급 밖의 출처 {hiddenCount}건은 가렸어요.
            </p>
          )}
          {sources.length ? (
            <ul className="space-y-3">
              {sources.map((source, index) => {
                const match =
                  typeof source.similarity === "number"
                    ? Math.round(Math.min(Math.max(source.similarity, 0), 1) * 100)
                    : null;
                return (
                  <li
                    key={source.id}
                    className="rounded-xl border border-line p-3 text-[13px]"
                  >
                    <div className="flex items-center justify-between gap-2 text-[12px] text-muted">
                      <span>
                        <strong className="mr-1 text-ink">[{index + 1}]</strong>
                        {stageLabels[source.type] ?? source.type}
                      </span>
                      {match != null && (
                        <span className="font-semibold text-green">관련도 {match}%</span>
                      )}
                    </div>
                    {source.hidden ? (
                      <p className="mt-1 mb-0 text-muted">
                        현재 접근 등급으로는 볼 수 없는 출처예요.
                      </p>
                    ) : !sourceHasText(source) && evidence.loading ? (
                      <p role="status" className="mt-1 mb-0 text-muted">
                        원문을 확인하는 중이에요...
                      </p>
                    ) : (
                      <>
                        <p className="mt-1 mb-0 whitespace-pre-line break-words text-ink">
                          {sourceText(source)}
                        </p>
                        {(recordedDate(source.recordedAt) || source.sessionId) && (
                          <p className="mt-1 mb-0 text-[11px] text-muted">
                            {[
                              recordedDate(source.recordedAt) &&
                                `기록일 ${recordedDate(source.recordedAt)}`,
                              source.sessionId && `대화 #${source.sessionId}`,
                            ]
                              .filter(Boolean)
                              .join(" · ")}
                          </p>
                        )}
                      </>
                    )}
                    {match != null && (
                      <div
                        className="mt-2 h-1.5 overflow-hidden rounded-full bg-line"
                        role="meter"
                        aria-label="출처 관련도"
                        aria-valuenow={match}
                        aria-valuemin={0}
                        aria-valuemax={100}
                      >
                        <div
                          className="h-full rounded-full bg-green"
                          style={{ width: `${match}%` }}
                        />
                      </div>
                    )}
                  </li>
                );
              })}
            </ul>
          ) : (
            <p className="m-0 text-[13px] text-muted">이 답변에 인용된 출처가 없어요.</p>
          )}
        </section>
      </div>
    </aside>
  );
}
