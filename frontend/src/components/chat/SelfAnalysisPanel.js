"use client";

import { useContext, useEffect, useEffectEvent, useState } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import { useAnalysisRefresh } from "@/app/context/AnalysisRefresh";
import { getMyCloneDashboard } from "@/app/apis/profileApi";
import FloatingPanel, { useFloatingPanel } from "./FloatingPanel";

// 자기 분석 현황(/owner/clone)과 같은 7개 분류 순서를 쓴다.
const profileDomains = [
    ["emotion", "정서·자극 반응"],
    ["values", "가치관"],
    ["interests", "관심·선호"],
    ["decision", "의사결정 방식"],
    ["habits", "생활·실행 습관"],
    ["relations", "대인관계 방식"],
    ["expression", "언어·표현 방식"],
];

function validScore(score) {
    return Number.isFinite(score) && score >= 0 && score <= 100 ? Math.round(score) : null;
}

// 평가 완료 시각을 서울 기준 날짜·시간으로 보여 준다. 평가 전이면 null이다.
const updatedFormat = new Intl.DateTimeFormat("ko-KR", {
    timeZone: "Asia/Seoul", month: "long", day: "numeric", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
});
function formatUpdatedAt(value) {
    const date = value ? new Date(value) : null;
    return date && !Number.isNaN(date.getTime()) ? updatedFormat.format(date) : null;
}

function Skeleton({ className = "" }) {
    return <span aria-hidden="true" className={`block rounded-md bg-line motion-safe:animate-pulse ${className}`} />;
}

// 채팅 영역 너비 기준. 펼친 패널(320px)이 대화 본문 옆에 들어가면 wide(FloatingPanel 공통 기준),
// 접힌 머리만 들어가면 narrow(기본 접힘), 이 값보다 좁으면 숨긴다.
const VISIBLE_MIN = 1120;

// 사용자 AI 대화 오른쪽 위에 떠 있는 패널로, 대화 영역 너비를 차지하지 않는다.
// 창 틀(위치·모양·머리 버튼·접힘 규칙)은 정보이용자 "응답 근거" 창과 같은 FloatingPanel을 쓴다.
export default function SelfAnalysisPanel() {
    const { jwt, authRevision } = useContext(AuthContext);
    const currentToken = useEffectEvent(() => jwt);
    const { refreshVersion } = useAnalysisRefresh();
    const panel = useFloatingPanel("everme.selfAnalysisCollapsed");
    const [retry, setRetry] = useState(0);
    const [result, setResult] = useState(null);
    const key = `${authRevision}:${refreshVersion}:${retry}`;

    useEffect(() => {
        if (!jwt) return;
        const controller = new AbortController();
        getMyCloneDashboard(currentToken(), controller.signal)
            .then(({ data }) => {
                const domains = Array.isArray(data?.domains) ? data.domains : [];
                setResult({
                    key,
                    overallScore: validScore(data?.assessment?.overallScore) ?? 0,
                    summary: data?.assessment?.summaryProfile,
                    completedAt: data?.assessment?.completedAt ?? null,
                    domains: profileDomains.map(([code, label]) => ({
                        code, label, score: validScore(domains.find((domain) => domain.domain === code)?.score),
                    })),
                });
            })
            .catch(() => { if (!controller.signal.aborted) setResult({ key, error: true }); });
        return () => controller.abort();
    }, [jwt, key]);

    const current = jwt && result?.key === key ? result : null;
    const loading = Boolean(jwt) && !current;
    const keywords = Array.isArray(current?.summary?.keywords) ? current.summary.keywords.slice(0, 3) : [];

    const visible = panel.areaWidth !== null && panel.areaWidth >= VISIBLE_MIN;

    if (!jwt) return null;
    return (
        <FloatingPanel panel={panel} title="자기 분석 현황" bodyId="self-analysis-body" busy={loading} hidden={!visible}
            widthClass="w-80" animated className="[@media(max-width:_760px)]:hidden"
            titleHidden={panel.collapsed && panel.narrow}
            summary={!loading && !current?.error ? <strong className="tabular-nums">이해도 {current.overallScore}%</strong> : null}
            bodyClassName="min-h-0 overflow-y-auto overscroll-contain border-t border-line [&_h2]:m-0 [&_h2]:text-[15px] [&_h2]:font-bold">
                {current?.error ? <div role="alert" className="p-5 text-sm text-muted">
                    <p className="m-0">분석 현황을 불러오지 못했어요.</p>
                    <button type="button" onClick={() => setRetry((value) => value + 1)}
                        className="mt-2 cursor-pointer text-green underline focus-visible:outline-2 focus-visible:outline-green">다시 시도</button>
                </div> : <>
                    <section aria-labelledby="self-analysis-summary" className="p-5">
                        <h2 id="self-analysis-summary">AI가 이해한 나의 모습</h2>
                        <div className="mt-3 flex items-center gap-4">
                            <div className="relative size-18 shrink-0" role="img"
                                aria-label={loading ? "불러오는 중" : `이해도 ${current.overallScore}%`}>
                                <svg viewBox="0 0 128 128" className="size-full -rotate-90" aria-hidden="true">
                                    <circle cx="64" cy="64" r="52" fill="none" strokeWidth="14" className="stroke-green-light" />
                                    {!loading && <circle cx="64" cy="64" r="52" fill="none" strokeWidth="14" strokeLinecap="round"
                                        pathLength="100" strokeDasharray={`${current.overallScore} ${100 - current.overallScore}`}
                                        className="stroke-green" />}
                                </svg>
                                <strong aria-hidden="true"
                                    className="absolute inset-0 flex items-center justify-center text-lg leading-none text-green tabular-nums">
                                    {loading ? "—" : <>{current.overallScore}<span className="text-xs">%</span></>}
                                </strong>
                            </div>
                            <div className="min-w-0">
                                {loading ? <div className="space-y-2"><Skeleton className="h-4 w-32" /><Skeleton className="h-3 w-40" /></div> : <>
                                    <p className="m-0 font-bold leading-snug break-keep">{current.summary?.title ?? "요약 프로필 준비 중"}</p>
                                    <p className="m-0 mt-1 text-[13px] leading-snug text-muted">
                                        {current.summary?.title ? "대화에서 발견한 나의 모습이에요." : "대화가 쌓이면 나를 이해한 요약이 생겨요."}
                                    </p>
                                </>}
                            </div>
                        </div>
                        {keywords.length > 0 && <ul className="m-0 mt-3 flex list-none flex-wrap gap-2 p-0" aria-label="발견한 키워드">
                            {keywords.map(({ label }) => (
                                <li key={label} className="rounded-full bg-green-light px-3 py-1 text-xs font-medium text-green">{label}</li>
                            ))}
                        </ul>}
                    </section>
                    <section aria-labelledby="self-analysis-domains" className="border-t border-line p-5">
                        <h2 id="self-analysis-domains">수집된 정보 현황</h2>
                        <ul className="m-0 mt-3 list-none space-y-2.5 p-0 text-[13px]">
                            {(loading ? profileDomains.map(([code, label]) => ({ code, label, score: null })) : current.domains)
                                .map(({ code, label, score }) => (
                                    <li key={code} className="grid grid-cols-[96px_minmax(0,1fr)_44px] items-center gap-2">
                                        <span className="font-medium break-keep">{label}</span>
                                        {loading ? <Skeleton className="h-2 w-full" /> : score !== null
                                            ? <progress value={score} max="100" aria-label={`${label} 정보 충분성`} className="block w-full min-w-0">{score} / 100</progress>
                                            : <div className="h-2 rounded-full bg-green-light" aria-hidden="true" />}
                                        <span className="text-right text-muted tabular-nums whitespace-nowrap">
                                            {loading ? "" : score === null ? "평가 전" : `${score}%`}
                                        </span>
                                    </li>
                                ))}
                        </ul>
                        <div className="mt-4 text-right text-xs leading-relaxed text-muted">
                            {loading ? <Skeleton className="ml-auto h-3 w-36" /> : <p className="m-0 tabular-nums">
                                {formatUpdatedAt(current.completedAt) ? `최근 업데이트 · ${formatUpdatedAt(current.completedAt)}` : "아직 분석 전이에요"}
                            </p>}
                            <p className="m-0">대화가 쌓이면 분석해서 반영돼요.</p>
                        </div>
                    </section>
                </>}
        </FloatingPanel>
    );
}
