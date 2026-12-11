"use client";

import { useContext, useEffect, useEffectEvent, useState, useSyncExternalStore } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import { getMyCloneDashboard, getMyDomainElementScores } from "@/app/apis/profileApi";
import { useAnalysisRefresh } from "@/app/context/AnalysisRefresh";
import Icon from "@/components/Icon";
import Card from "@/components/Card";
import Badge from "@/components/Badge";
import AnalysisProgressRing from "./AnalysisProgressRing";
import AnalysisProgressTooltip from "./AnalysisProgressTooltip";
import ProfileElementTooltip from "./ProfileElementTooltip";
import { analysisProgress } from "./analysisProgress.mjs";
import useChartAnimation from "./useChartAnimation";

const profileDomains = [
    ["emotion", "정서·자극 반응"],
    ["values", "가치관"],
    ["interests", "관심·선호"],
    ["decision", "의사결정 방식"],
    ["habits", "생활·실행 습관"],
    ["relations", "대인관계 방식"],
    ["expression", "언어·표현 방식"],
];
const criterionLabels = [
    ["coverage", "요소 범위"], ["evidenceQuality", "근거 충분성"],
    ["contextualDiversity", "상황 다양성"], ["consistency", "일관성 확인"],
];

// 데이터를 기다리는 동안 실제 내용이 들어갈 자리를 유지한다.
function Skeleton({ className = "" }) {
    return <span aria-hidden="true" className={`block rounded-md bg-line motion-safe:animate-pulse ${className}`} />;
}

// 평가 결과를 화면의 7개 분류에 연결한다. 결과가 없는 분류는 평가 전으로 표시한다.
function getInformation(assessment) {
    const domains = assessment?.domains ?? [];
    if (!Array.isArray(domains)) throw new Error("평가 응답 형식이 올바르지 않아요.");
    return profileDomains.map(([code, label]) => {
        const domain = domains.find((domain) => domain.domain === code);
        const score = domain?.score;
        if (score != null && (!Number.isFinite(score) || score < 0 || score > 100)) {
            throw new Error("충분성 점수가 올바르지 않아요.");
        }
        return [label, score ?? null, domain];
    });
}

function subscribeToClock(onChange) {
    const timer = setInterval(onChange, 60_000);
    return () => clearInterval(timer);
}

function getCurrentMinute() {
    return Math.floor(Date.now() / 60_000);
}

function getServerMinute() {
    return null;
}

function formatUpdatedTime(completedAt, currentMinute) {
    if (!completedAt || Number.isNaN(new Date(completedAt).getTime())) return "평가 전";
    if (currentMinute === null) return "—";
    const updatedAt = new Date(completedAt);
    const now = currentMinute * 60_000;
    const minutes = Math.max(0, Math.floor((now - updatedAt.getTime()) / 60_000));
    const seoulOffset = 9 * 60 * 60 * 1000;
    const days =
        Math.floor((now + seoulOffset) / 86_400_000) -
        Math.floor((updatedAt.getTime() + seoulOffset) / 86_400_000);
    if (minutes < 1) return "방금 전";
    if (minutes < 60) return `${minutes}분 전`;
    if (days === 0) return `${Math.floor(minutes / 60)}시간 전`;
    if (days === 1) return "어제";
    return `${days}일 전`;
}

// 7가지 유형별 데이터 충족도 가져오기
export default function CloneDashboard() {
    const { jwt, authRevision, isInitialized, user } = useContext(AuthContext);
    const authenticated = Boolean(jwt);
    const currentToken = useEffectEvent(() => jwt);
    const [profile, setProfile] = useState(null);
    const [profileError, setProfileError] = useState(null);
    const [localRetryCount, setRetryCount] = useState(0);
    const { refreshing, refreshProgress, refreshVersion, refreshAnalysis } = useAnalysisRefresh();
    const retryCount = `${localRetryCount}:${refreshVersion}`;
    const [selectedDomain, setSelectedDomain] = useState(null);
    const [elementResult, setElementResult] = useState(null);
    const [elementError, setElementError] = useState(null);
    const [elementRetry, setElementRetry] = useState(0);
    const activeDomain = selectedDomain?.authRevision === authRevision ? selectedDomain.code : "emotion";
    const elementKey = `${retryCount}:${elementRetry}`;
    const currentElements = authenticated && elementResult?.authRevision === authRevision ? elementResult : null;
    const elementsFailed = elementError?.authRevision === authRevision && elementError?.domain === activeDomain
        && elementError?.key === elementKey;
    const elementsPending = authenticated && !elementsFailed
        && (!currentElements || currentElements.domain !== activeDomain || currentElements.key !== elementKey);
    const displayedDomain = currentElements?.domain ?? activeDomain;
    const activeDomainLabel = profileDomains.find(([code]) => code === displayedDomain)?.[1];

    useEffect(() => {
        if (!authenticated || !activeDomain) return;
        const controller = new AbortController();
        getMyDomainElementScores(currentToken(), activeDomain, controller.signal).then(({ data }) => {
            if (controller.signal.aborted) return;
            if (data.domain !== activeDomain || !Array.isArray(data.elements) || data.elements.length !== 20
                || data.elements.some((element) => !element.code || !element.label
                    || (element.score !== null && (!Number.isFinite(element.score) || element.score < 0 || element.score > 100)))) {
                throw new Error("성향 요소 응답이 올바르지 않아요.");
            }
            setElementResult({ authRevision, domain: activeDomain, key: elementKey, elements: data.elements });
            setElementError(null);
        }).catch(() => {
            if (!controller.signal.aborted) setElementError({ authRevision, domain: activeDomain, key: elementKey });
        });
        return () => controller.abort();
    }, [authenticated, authRevision, activeDomain, elementKey]);
    useEffect(() => {
        if (!isInitialized || !authenticated) return; // context가 비거나, jwt가 없으면 리턴
        const controller = new AbortController(); // 진행 중 API 요청 취소하는 브라우저 객체 (페이지 떠나거나 JWT 바뀌면 이전 요청 취소)
        async function loadProfile() {
            try {
                const { data } = await getMyCloneDashboard(currentToken(), controller.signal);
                const information = getInformation(data);
                const statistics = data.statistics;
                if (!Number.isSafeInteger(statistics?.userMessageCount) || statistics.userMessageCount < 0
                    || !Number.isSafeInteger(statistics?.completedAssessmentCount) || statistics.completedAssessmentCount < 0) {
                    throw new Error("통계 응답 형식이 올바르지 않아요.");
                }
                if (controller.signal.aborted) {
                    return;
                }
                setProfile({ authRevision, retryCount, information, assessment: data.assessment, statistics });
                setProfileError(null);
            } catch {
                if (controller.signal.aborted) return;
                setProfileError({ authRevision, retryCount });
            }
        }

        loadProfile();
        return () => controller.abort();
    }, [authenticated, authRevision, isInitialized, retryCount]);

    const currentProfile = authenticated && profile?.authRevision === authRevision ? profile : null;
    const profileFailed = profileError?.authRevision === authRevision && profileError?.retryCount === retryCount;
    const information = currentProfile?.information ?? [];
    const currentMinute = useSyncExternalStore(
        subscribeToClock,
        getCurrentMinute,
        getServerMinute,
    );
    const assessment = currentProfile?.assessment;
    const completeness = currentProfile && !currentProfile.error
        ? (Number.isFinite(assessment?.overallScore) ? assessment.overallScore : 0)
        : null;
    const summary = assessment?.summaryProfile;
    const keywords = Array.isArray(summary?.keywords) ? summary.keywords : [];
    const [selectedKeyword, setSelectedKeyword] = useState("");
    const activeKeyword = keywords.find((keyword) => keyword.label === selectedKeyword) ?? keywords[0];
    const statistics = currentProfile?.statistics;
    const isLoading = !isInitialized || (authenticated && !currentProfile && !profileFailed);
    const isReady = Boolean(jwt && currentProfile && !currentProfile.error);
    const elementsLoading = !isInitialized || (elementsPending && !currentElements);
    const placeholder = isLoading ? "불러오는 중" : "—";
    const animatedCompleteness = useChartAnimation([completeness ?? 0], `${authRevision}:${retryCount}`, 1500)[0];
    const animatedStatistics = useChartAnimation(
        [statistics?.userMessageCount ?? 0, statistics?.completedAssessmentCount ?? 0],
        `${authRevision}:${retryCount}`, 1200);
    const animatedInformation = useChartAnimation(information.map(([, value]) => value ?? 0), `${authRevision}:${retryCount}`, 900);
    const animatedElements = useChartAnimation(
        (currentElements?.elements ?? []).map((element) => element.score === null ? 0 : (element.score - 50) * 2),
        `${authRevision}:${currentElements?.domain}:${currentElements?.key}`, 750);
    const formatAnimated = (value) => Math.round(value * 100) / 100;

    return (
        <>
            {isLoading && <p role="status" className="sr-only">대시보드를 불러오고 있어요.</p>}
            <div className="grid grid-cols-4 gap-x-8 gap-y-2 mb-8 [&_>_.ui-card]:m-0 [@media(max-width:_1100px)]:grid-cols-2 [@media(max-width:_760px)]:gap-3">
                {[
                    ["누적 대화 수", isReady ? `${Math.floor(animatedStatistics[0]).toLocaleString("ko-KR")}건` : placeholder],
                    ["누적 평가 수", isReady ? `${Math.floor(animatedStatistics[1]).toLocaleString("ko-KR")}회` : placeholder,],
                    ["발견한 키워드", isReady ? (keywords[0]?.label ?? "발견 전") : placeholder],
                    [
                        "최근 업데이트",
                        isReady ? formatUpdatedTime(assessment?.completedAt, currentMinute) : placeholder,
                    ],
                ].map(([label, value]) => (
                    <Card key={label} className="flex flex-col">
                        <div className="flex min-h-8 items-center justify-between gap-3 mb-2">
                            <p className="flex min-w-0 flex-wrap items-baseline gap-x-2 gap-y-1 text-[13px] text-muted m-0">
                                <span>{label}</span>
                            </p>
                            {label === "최근 업데이트" && (
                                <AnalysisProgressTooltip job={refreshProgress}>
                                <button type="button" onClick={refreshAnalysis}
                                    disabled={!isInitialized || !jwt || refreshing}
                                    aria-label={refreshProgress?.jobId ? `${analysisProgress(refreshProgress).label} · ${refreshing ? "처리 중" : "새로고침"}` : "새로고침"}
                                    aria-busy={refreshing}
                                    className={`inline-flex size-8 shrink-0 items-center justify-center rounded-lg text-green hover:bg-green-light focus-visible:outline-2 focus-visible:outline-green disabled:pointer-events-none disabled:cursor-not-allowed ${refreshing ? "disabled:opacity-100" : "disabled:opacity-50"}`}>
                                    <span className="relative inline-flex size-8 items-center justify-center">
                                        {refreshProgress?.jobId && <AnalysisProgressRing job={refreshProgress} />}
                                        <span className={refreshing ? "inline-flex motion-safe:animate-spin" : "inline-flex"}>
                                            <Icon name="refresh-single" size={17} />
                                        </span>
                                    </span>
                                </button>
                                </AnalysisProgressTooltip>
                            )}
                        </div>
                        <div className="flex flex-col-reverse items-start gap-1 mb-1">
                            {label === "최근 업데이트" && <span className="min-w-0 text-[11px] text-muted tabular-nums">
                                {isReady && assessment?.completedAt && !Number.isNaN(new Date(assessment.completedAt).getTime())
                                    ? new Intl.DateTimeFormat("ko-KR", {
                                        timeZone: "Asia/Seoul", year: "numeric", month: "2-digit", day: "2-digit",
                                        hour: "2-digit", minute: "2-digit", hourCycle: "h23",
                                    }).format(new Date(assessment.completedAt))
                                    : isLoading ? <Skeleton className="h-3 w-24" /> : isReady ? "평가 전" : placeholder}
                            </span>}
                            <strong className="block text-[24px] font-semibold leading-tight tabular-nums [@media(max-width:_760px)]:text-[20px]">
                                {isLoading ? <Skeleton className="h-8 w-24" /> : value}
                            </strong>
                        </div>
                    </Card>
                ))}
            </div>

            <div className="grid grid-cols-[7fr_5fr] items-start gap-x-12 gap-y-8 [&_>_.ui-card]:m-0 [@media(max-width:_1100px)]:grid-cols-1">
                <Card>
                    <div className="flex items-center justify-between gap-4 mb-7 [&_h2]:m-0">
                        <h2>AI가 이해한 나의 모습</h2>
                        <Badge>요약 프로필</Badge>
                    </div>
                    {isLoading ? <div aria-hidden="true">
                        <div className="flex items-center gap-7 [@media(max-width:_760px)]:flex-col [@media(max-width:_760px)]:items-start">
                            <div className="flex size-40 shrink-0 items-center justify-center rounded-full border-[12px] border-line motion-safe:animate-pulse">
                                <Skeleton className="h-9 w-16" />
                            </div>
                            <div className="min-w-0 flex-1 space-y-3 [@media(max-width:_760px)]:w-full">
                                <Skeleton className="h-3 w-40 max-w-full" />
                                <Skeleton className="h-7 w-56 max-w-full" />
                                <div className="space-y-2"><Skeleton className="h-4 w-full" /><Skeleton className="h-4 w-4/5" /></div>
                                <div className="flex flex-wrap gap-2">{[0, 1, 2].map((index) => <Skeleton key={index} className="h-11 w-20" />)}</div>
                            </div>
                        </div>
                        <div className="mt-6 mb-5 space-y-3 rounded-xl bg-surface p-4">
                            <Skeleton className="h-5 w-28" /><Skeleton className="h-4 w-full" /><Skeleton className="h-4 w-3/4" />
                        </div>
                    </div> : <>
                    <div className="flex items-center gap-7 [@media(max-width:_760px)]:flex-col [@media(max-width:_760px)]:items-start">
                        <div
                            className="relative size-40 shrink-0"
                            role="img"
                            aria-label={completeness === null ? "불러오는 중" : `${completeness}%`}
                        >
                            <svg
                                viewBox="0 0 128 128"
                                className="size-full -rotate-90"
                                aria-hidden="true"
                            >
                                <circle
                                    cx="64"
                                    cy="64"
                                    r="52"
                                    fill="none"
                                    strokeWidth="12"
                                    className="stroke-green-light"
                                />
                                <circle
                                    cx="64"
                                    cy="64"
                                    r="52"
                                    fill="none"
                                    strokeWidth="12"
                                    strokeLinecap="round"
                                    pathLength="100"
                                    strokeDasharray={`${animatedCompleteness} ${100 - animatedCompleteness}`}
                                    className="stroke-green"
                                />
                            </svg>
                            <div
                                className="absolute inset-0 flex flex-col items-center justify-center gap-2"
                                aria-hidden="true"
                            >
                                <strong className="grid -translate-x-[4px] grid-cols-[100px_18px] items-baseline gap-1 text-[30px] leading-none text-green tabular-nums">
                                    <span className="text-right">{completeness === null ? "—" : formatAnimated(animatedCompleteness)}</span>
                                    <span className="text-left text-[16px]">{completeness !== null ? "%" : ""}</span>
                                </strong>
                            </div>
                        </div>
                        <div className="min-w-0">
                            <p className="text-[12px] text-muted mb-2">
                                {user?.name ? `${user.name}님의 대화에서 발견한 모습` : "대화에서 발견한 나의 모습"}
                            </p>
                            <h3 className="text-[24px] mt-0 mb-3 tracking-[-0.5px]">
                                {summary?.title ?? "요약 프로필 준비 중"}
                            </h3>
                            <p className="text-[14px] leading-relaxed text-muted mb-4">
                                {summary?.description ?? "평가 결과가 쌓이면 나를 이해한 요약을 확인할 수 있어요."}
                            </p>
                            <div className="flex flex-wrap gap-2" role="group" aria-label="프로필 키워드">
                                {keywords.map(({ label: tag }) => (
                                    <button
                                        key={tag}
                                        type="button"
                                        aria-pressed={activeKeyword?.label === tag}
                                        aria-controls="keyword-description"
                                        onClick={() => setSelectedKeyword(tag)}
                                        className={
                                            "inline-flex min-h-11 items-center justify-center rounded-[7px] border px-3 py-2 text-[13px] font-medium cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-green " +
                                            (activeKeyword?.label === tag
                                                ? "border-green bg-green text-white"
                                                : "border-transparent bg-green-light text-green hover:border-green")
                                        }
                                    >
                                        {tag}
                                    </button>
                                ))}
                            </div>
                        </div>
                    </div>
                    <p
                        id="keyword-description"
                        aria-live="polite"
                        aria-atomic="true"
                        className="rounded-xl bg-surface p-4 text-[14px] leading-relaxed mt-6 mb-5"
                    >
                        <strong className="mb-2 block text-green">{activeKeyword?.label ?? "발견한 키워드가 없어요"}</strong>
                        {activeKeyword?.description ?? "대화를 나누며 나의 관심사와 성향을 알아가 봐요."}
                    </p>
                    </>}
                </Card>

                <Card>
                    <h2>수집된 정보 현황</h2>
                    {isInitialized && !jwt && (
                        <p role="status" className="text-muted">로그인 후 수집된 정보를 확인할 수 있어요.</p>
                    )}
                    {jwt && profileFailed && (
                        <div role="alert" className="text-muted">
                            <p>수집된 정보를 불러오지 못했어요.</p>
                            <button type="button" onClick={() => setRetryCount((count) => count + 1)}
                                className="text-green underline cursor-pointer">다시 시도</button>
                        </div>
                    )}
                    <div className="space-y-2">
                        {isLoading && profileDomains.map(([code, label]) => <div key={code} aria-hidden="true"
                            className="grid grid-cols-[110px_minmax(0,1fr)_56px] items-center gap-3 rounded-lg p-2 text-[13px] [@media(max-width:_760px)]:grid-cols-[96px_minmax(0,1fr)_48px] [@media(max-width:_760px)]:gap-2">
                            <span className="font-medium break-keep">{label}</span>
                            <Skeleton className="h-2 w-full" /><Skeleton className="ml-auto h-4 w-10" />
                        </div>)}
                        {information.map(([label, value, domain], index) => (
                            <div key={label}>
                                <button type="button" onClick={() => setSelectedDomain({ authRevision, code: profileDomains[index][0] })}
                                    aria-pressed={displayedDomain === profileDomains[index][0]} aria-controls="profile-elements-card"
                                    className={`grid w-full grid-cols-[110px_minmax(0,1fr)_56px] items-center gap-3 rounded-lg p-2 text-left text-[13px] cursor-pointer hover:bg-green-light focus-visible:outline-2 focus-visible:outline-green [@media(max-width:_760px)]:grid-cols-[96px_minmax(0,1fr)_48px] [@media(max-width:_760px)]:gap-2 ${displayedDomain === profileDomains[index][0] ? "bg-green-light ring-1 ring-green" : ""}`}>
                                    <span className="font-medium break-keep">{label}</span>
                                    {value !== null ? <progress
                                        value={animatedInformation[index] ?? 0}
                                        aria-valuenow={value}
                                        max="100"
                                        aria-label={`${label} 정보 충분성`}
                                        className="block w-full min-w-0"
                                    >
                                        {value} / 100
                                    </progress> : <div className="h-2 rounded-full bg-green-light" aria-hidden="true" />}
                                    <span className="text-right text-muted tabular-nums whitespace-nowrap">
                                        {value === null ? "평가 전" : <>{formatAnimated(animatedInformation[index] ?? 0)}<span className="text-[11px]"> %</span></>}
                                    </span>
                                </button>
                                {/* {domain && (domain.explanation || Object.keys(domain.criteria ?? {}).length > 0 || domain.missingInformation?.length > 0 || domain.suggestedQuestions?.length > 0) && (
                  <details className="mt-3 rounded-lg border border-line p-3 text-[13px]">
                    <summary className="cursor-pointer text-green focus-visible:outline-2 focus-visible:outline-green">{label} 평가 상세</summary>
                    {domain.explanation && <p className="text-muted mt-3 mb-2">{domain.explanation}</p>}
                    {Number.isInteger(domain.coveredElementCount) && <p className="text-muted mb-2">근거 확보 요소 {domain.coveredElementCount} / 20개</p>}
                    {domain.criteria && <dl className="space-y-3 my-3">
                      {criterionLabels.map(([key, title]) => {
                        const criterion = domain.criteria[key];
                        const score = typeof criterion === "number" ? criterion : criterion?.score;
                        if (!Number.isFinite(score)) return null;
                        return <div key={key}>
                          <dt className="font-medium">{title} · {score} / 100{criterion?.weight != null ? ` (비중 ${criterion.weight}%)` : ""}</dt>
                          {criterion?.explanation && <dd className="m-0 mt-1 text-muted">{criterion.explanation}</dd>}
                        </div>;
                      })}
                    </dl>}
                    {domain.missingInformation?.length > 0 && <div className="mt-3"><p className="font-medium mb-1">더 필요한 정보</p><ul className="list-disc pl-5 text-muted space-y-1">{domain.missingInformation.map((text, index) => <li key={index}>{text}</li>)}</ul></div>}
                    {domain.suggestedQuestions?.length > 0 && <div className="mt-3"><p className="font-medium mb-1">다음에 이야기해 볼 질문</p><ul className="list-disc pl-5 text-muted space-y-1">{domain.suggestedQuestions.map((text, index) => <li key={index}>{text}</li>)}</ul></div>}
                  </details>
                )} */}
                            </div>
                        ))}
                    </div>
                </Card>
            </div>
            {activeDomain && (
                <section id="profile-elements-card" aria-labelledby="profile-elements-title" className="mt-5">
                    <Card>
                        <div className="flex items-center justify-between gap-4 mb-3">
                            <h2 id="profile-elements-title" className="m-0">세부 성향 ㅡ {activeDomainLabel}</h2>
                        </div>
                        {elementsPending && <p role="status" className="sr-only">성향 요소를 불러오고 있어요.</p>}
                        {isInitialized && !authenticated && <p className="text-muted">로그인 후 세부 성향을 확인할 수 있어요.</p>}
                        {elementsFailed && <div role="alert" className="text-muted">{profileDomains.find(([code]) => code === activeDomain)?.[1]} 성향 요소를 불러오지 못했어요. <button type="button" onClick={() => setElementRetry((value) => value + 1)} className="text-green underline">다시 시도</button></div>}
                        {(elementsLoading || currentElements?.elements) && (
                            <div className="flex min-w-0" aria-busy={elementsPending}>
                                <div aria-hidden="true" className="relative h-80 w-14 shrink-0 text-right text-[12px] text-muted">
                                    <span className="absolute right-2 top-0 -translate-y-1/2">+100%</span>
                                    <span className="absolute right-2 top-1/4 -translate-y-1/2">+50%</span>
                                    <span className="absolute right-2 top-1/2 -translate-y-1/2 font-bold text-ink">0%</span>
                                    <span className="absolute right-2 top-3/4 -translate-y-1/2">-50%</span>
                                    <span className="absolute right-2 bottom-0 translate-y-1/2">-100%</span>
                                </div>
                                {/* 기존 그래프 너비를 유지하며 넘치는 지표명은 스크롤 영역 없이 표시한다. */}
                                <div className="min-w-0 flex-1 overflow-visible pb-3 pt-6 -mt-6" role="region" aria-label={`${activeDomainLabel} 20개 요소 세로 막대그래프`}>
                                    <div className="relative mr-24 grid min-w-[1040px] grid-cols-20">
                                        <div aria-hidden="true" className="pointer-events-none absolute inset-x-0 top-0 h-80 border-l border-line">
                                            <div className="absolute inset-x-0 top-0 border-t border-line" />
                                            <div className="absolute inset-x-0 top-1/4 border-t border-line" />
                                            <div className="absolute inset-x-0 top-1/2 border-t-2 border-ink/50" />
                                            <div className="absolute inset-x-0 top-3/4 border-t border-line" />
                                            <div className="absolute inset-x-0 bottom-0 border-t border-line" />
                                        </div>
                                        {elementsLoading ? Array.from({ length: 20 }, (_, index) => <div key={index} aria-hidden="true" className="relative min-w-0 px-2 text-center">
                                            <div className="relative mx-auto h-80 w-8"><span className="pointer-events-none absolute bottom-0 left-1/2 top-1/2 -translate-x-1/2 border-l border-dashed border-muted/25" /><Skeleton className="absolute inset-x-0 top-1/4 h-1/2" /><span className="absolute bottom-0 left-1/2 h-5 w-px -translate-x-1/2 translate-y-full bg-muted/35" /></div>
                                            <div className="relative mt-5 h-24"><span className="absolute left-1/2 top-0 w-28 -translate-y-full origin-bottom-left rotate-[35deg] border-b border-muted/35 pb-1"><Skeleton className="h-3 w-full" /></span></div>
                                            <Skeleton className="mx-auto mt-1 h-4 w-9" />
                                        </div>) : currentElements.elements.map((element, index) => {
                                            const percentage = element.score === null ? null : Math.round((element.score - 50) * 200) / 100;
                                            const text = percentage === null ? "미확인" : `${percentage > 0 ? "+" : ""}${percentage}%`;
                                            const animatedPercentage = animatedElements[index] ?? 0;
                                            return <ProfileElementTooltip key={element.code} element={element} text={text}>
                                                <div role={percentage === null ? "img" : "meter"} aria-label={percentage === null ? `${element.label} 미확인` : element.label}
                                                    aria-valuemin={percentage === null ? undefined : -100} aria-valuemax={percentage === null ? undefined : 100}
                                                    aria-valuenow={percentage ?? undefined} aria-valuetext={text}
                                                    className="relative mx-auto h-80 w-6">
                                                    <span aria-hidden="true" className="pointer-events-none absolute bottom-0 left-1/2 top-1/2 -translate-x-1/2 border-l border-dashed border-muted/25" />
                                                    <span aria-hidden="true" className="absolute bottom-0 left-1/2 h-5 w-px -translate-x-1/2 translate-y-full bg-muted/35" />
                                                    {percentage !== null && percentage !== 0 && <span className={`absolute inset-x-0 ${percentage < 0 ? "bg-muted saturate-50 brightness-[0.85]" : "bg-green"}`}
                                                        style={{ top: `${percentage > 0 ? 50 - animatedPercentage / 2 : 50}%`, height: `${Math.abs(animatedPercentage) / 2}%` }} />}
                                                    {percentage === 0 && <span className="absolute left-1/2 top-1/2 size-2 -translate-x-1/2 -translate-y-1/2 rounded-full bg-green" />}
                                                    <span aria-hidden="true"
                                                        className={`absolute left-1/2 -translate-x-1/2 whitespace-nowrap text-[11px] leading-4 tabular-nums text-muted ${percentage !== null && percentage < 0 ? "mt-1" : "-translate-y-full -mt-1"}`}
                                                        style={{ top: `${percentage === null ? 50 : 50 - animatedPercentage / 2}%` }}>
                                                        {percentage === null ? text : `${animatedPercentage > 0 ? "+" : ""}${formatAnimated(animatedPercentage)}%`}
                                                    </span>
                                                </div>
                                                <span className="relative mt-5 block h-24" title={element.label}>
                                                    <span className="absolute left-1/2 top-0 w-max -translate-y-full origin-bottom-left rotate-[35deg] whitespace-nowrap border-b border-muted/35 pb-1 pr-1 text-left text-[12px] leading-[14px]">{element.label}</span>
                                                </span>
                                            </ProfileElementTooltip>;
                                        })}
                                    </div>
                                </div>
                            </div>
                        )}
                    </Card>
                </section>
            )}
        </>
    );
}
