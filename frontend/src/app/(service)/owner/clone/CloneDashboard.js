"use client";

import { useContext, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { AuthContext } from "@/app/context/AuthContext";
import { getMyAnalysisProfile, refreshMyAnalysis } from "@/app/apis/profileApi";
import Icon from "@/components/Icon";
import Card from "@/components/Card";
import Badge from "@/components/Badge";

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

// 평가 결과를 화면의 7개 분류에 연결한다. 결과가 없는 분류는 평가 전으로 표시한다.
function getInformation(assessment) {
  const domains = assessment?.domains ?? [];
  if (!Array.isArray(domains)) throw new Error("평가 응답 형식이 올바르지 않습니다.");
  return profileDomains.map(([code, label]) => {
    const domain = domains.find((domain) => domain.domain === code);
    const score = domain?.score;
    if (score != null && (!Number.isFinite(score) || score < 0 || score > 100)) {
      throw new Error("충분성 점수가 올바르지 않습니다.");
    }
    return [label, score ?? null, domain];
  });
}

const completedAtFormatter = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Seoul",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

function formatCompletedAt(completedAt) {
  if (!completedAt || Number.isNaN(new Date(completedAt).getTime())) return "완료된 평가가 없습니다.";
  return `${completedAtFormatter.format(new Date(completedAt)).replaceAll("-", ".")} 평가 완료`;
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
  const { jwt, isInitialized, user } = useContext(AuthContext);
  const [profile, setProfile] = useState(null);
  const [retryCount, setRetryCount] = useState(0);
  const [refreshing, setRefreshing] = useState(false);
  const [refreshNotice, setRefreshNotice] = useState(null);
  const refreshRequestRef = useRef(false);
  const currentJwtRef = useRef(jwt);
  useEffect(() => { currentJwtRef.current = jwt; }, [jwt]);

  async function refreshAnalysis() {
    if (!jwt || refreshRequestRef.current) return;
    refreshRequestRef.current = true;
    setRefreshing(true);
    setRefreshNotice(null);
    try {
      const { data } = await refreshMyAnalysis(jwt);
      if (currentJwtRef.current !== jwt) return;
      const failed = data.failedSessions > 0 || data.assessmentFailed;
      setRefreshNotice({ jwt, error: failed, text: failed
        ? `${data.analyzedSessions}개 세션을 분석했습니다. ${data.failedSessions > 0 ? `${data.failedSessions}개 세션 분석에 실패했습니다. ` : ""}${data.assessmentFailed ? "대시보드 평가에 실패했습니다. " : ""}다시 시도해 주세요.`
        : data.analyzedSessions > 0 ? `${data.analyzedSessions}개 세션 분석과 대시보드 갱신을 완료했습니다.` : "미분석 대화가 없습니다. 최신 평가를 확인했습니다." });
      setRetryCount((count) => count + 1);
    } catch (failure) {
      if (currentJwtRef.current !== jwt) return;
      setRefreshNotice({ jwt, error: true, text: failure.response?.data?.message ?? "분석 요청에 실패했습니다. 다시 시도해 주세요." });
    } finally {
      refreshRequestRef.current = false;
      setRefreshing(false);
    }
  }

  useEffect(() => {
    if (!isInitialized || !jwt) return; // context가 비거나, jwt가 없으면 리턴
    const controller = new AbortController(); // 진행 중 API 요청 취소하는 브라우저 객체 (페이지 떠나거나 JWT 바뀌면 이전 요청 취소)
    async function loadProfile() {
      try {
        const { data } = await getMyAnalysisProfile(jwt, controller.signal);
        const information = getInformation(data);
        const statistics = data.statistics;
        if (!Number.isSafeInteger(statistics?.userMessageCount) || statistics.userMessageCount < 0
          || !Number.isSafeInteger(statistics?.completedAssessmentCount) || statistics.completedAssessmentCount < 0) {
          throw new Error("통계 응답 형식이 올바르지 않습니다.");
        }
        if (controller.signal.aborted) {
          return;
        }
        setProfile({ jwt, retryCount, information, assessment: data.assessment, statistics });
      } catch {
        if (controller.signal.aborted) return;
        setProfile({ jwt, retryCount, error: true });
      }
    }

    loadProfile();
    return () => controller.abort();
  }, [jwt, isInitialized, retryCount]);

  const currentProfile = profile?.jwt === jwt && profile?.retryCount === retryCount ? profile : null;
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
  const isLoading = !isInitialized || (jwt && !currentProfile);
  const isReady = Boolean(jwt && currentProfile && !currentProfile.error);
  const placeholder = isLoading ? "불러오는 중" : "—";

  return (
    <>
      <div className="grid grid-cols-4 gap-4 mb-5 [&_>_.ui-card]:m-0 [@media(max-width:_1100px)]:grid-cols-2 [@media(max-width:_760px)]:gap-3">
        {[
          ["누적 대화 수", isReady ? `${statistics.userMessageCount.toLocaleString("ko-KR")}건` : placeholder, "지금까지 보낸 나의 메시지"],
          ["누적 평가 수", isReady ? `${statistics.completedAssessmentCount.toLocaleString("ko-KR")}회` : placeholder, "완료된 클론 충분성 평가"],
          ["발견한 키워드", isReady ? (keywords[0]?.label ?? "발견 전") : placeholder,
            isReady ? (keywords.slice(1, 3).map((keyword) => keyword.label).join(" · ") || "평가에서 발견한 주요 키워드") : "평가에서 발견한 주요 키워드"],
          [
            "최근 업데이트",
            isReady ? formatUpdatedTime(assessment?.completedAt, currentMinute) : placeholder,
            isReady ? formatCompletedAt(assessment?.completedAt) : "클론 충분성 평가 완료 시각",
          ],
        ].map(([label, value, detail]) => (
          <Card key={label}>
            <div className="flex items-center justify-between gap-3 mb-4">
              <p className="text-[13px] text-muted m-0">{label}</p>
              {label === "최근 업데이트" && (
                <button type="button" onClick={refreshAnalysis}
                  disabled={!isInitialized || !jwt || refreshing}
                  aria-label={refreshing ? "미분석 대화 분석 중" : "미분석 대화 분석 및 대시보드 새로고침"}
                  title="미분석 대화 분석 및 새로고침" aria-busy={refreshing}
                  className="inline-flex size-8 shrink-0 items-center justify-center rounded-lg text-green hover:bg-green-light focus-visible:outline-2 focus-visible:outline-green disabled:opacity-50 disabled:cursor-not-allowed">
                  <span className={refreshing ? "inline-flex motion-safe:animate-spin" : "inline-flex"}>
                    <Icon name="refresh-single" size={17} />
                  </span>
                </button>
              )}
            </div>
            <strong className="block text-[28px] leading-tight tabular-nums mb-3 [@media(max-width:_760px)]:text-[24px]">
              {value}
            </strong>
            <p className="text-[12px] text-green m-0">{detail}</p>
            {label === "최근 업데이트" && refreshing && <p role="status" className="text-[12px] text-muted mt-3 mb-0">미분석 대화를 분석하고 있어요…</p>}
            {label === "최근 업데이트" && refreshNotice?.jwt === jwt && (
              <p role={refreshNotice.error ? "alert" : "status"} className="text-[12px] text-muted mt-3 mb-0">{refreshNotice.text}</p>
            )}
          </Card>
        ))}
      </div>

      <div className="grid grid-cols-[1.4fr_1fr] items-start gap-5 [&_>_.ui-card]:m-0 [@media(max-width:_1100px)]:grid-cols-1">
        <Card>
          <div className="flex items-center justify-between gap-4 mb-7 [&_h2]:m-0">
            <h2>AI가 이해한 나의 모습</h2>
            <Badge>요약 프로필</Badge>
          </div>
          <div className="flex items-center gap-7 [@media(max-width:_760px)]:flex-col [@media(max-width:_760px)]:items-start">
            <div
              className="relative size-40 shrink-0"
              role="img"
              aria-label={completeness === null ? "정보 충분성 불러오는 중" : `정보 충분성 ${completeness}%`}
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
                  strokeDasharray={`${completeness ?? 0} ${100 - (completeness ?? 0)}`}
                  className="stroke-green"
                />
              </svg>
              <div
                className="absolute inset-0 flex flex-col items-center justify-center gap-2"
                aria-hidden="true"
              >
                <strong className="text-[34px] leading-none text-green tabular-nums">
                  {completeness ?? "—"}
                  {completeness !== null && <span className="text-[17px]">%</span>}
                </strong>
                <span className="text-[11px] text-muted">정보 충분성</span>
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
            {activeKeyword?.description ?? "대화를 통해 관심사와 성향에 대한 근거를 쌓아보세요."}
          </p>
          <p className="text-[12px] text-muted m-0">
            새로운 대화가 쌓이면 요약 프로필도 함께 갱신됩니다.
          </p>
        </Card>

        <Card>
          <h2>수집된 정보 현황</h2>
          {(!isInitialized || (jwt && !currentProfile)) && (
            <p role="status" className="text-muted">수집된 정보를 불러오는 중입니다.</p>
          )}
          {isInitialized && !jwt && (
            <p role="status" className="text-muted">로그인 후 수집된 정보를 확인할 수 있어요.</p>
          )}
          {jwt && currentProfile?.error && (
            <div role="alert" className="text-muted">
              <p>수집된 정보를 불러오지 못했습니다.</p>
              <button type="button" onClick={() => setRetryCount((count) => count + 1)}
                className="text-green underline cursor-pointer">다시 시도</button>
            </div>
          )}
          <div className="space-y-5">
            {information.map(([label, value, domain]) => (
              <div key={label}>
                <div className="flex items-center justify-between gap-4 text-[13px] mb-2">
                  <span className="font-medium">{label}</span>
                  <span className="text-muted tabular-nums">
                    {value === null ? "평가 전" : <>{value}<span className="text-[11px]"> / 100</span></>}
                  </span>
                </div>
                {value !== null ? <progress
                  value={value}
                  max="100"
                  aria-label={`${label} 정보 충분성`}
                  className="block"
                >
                  {value} / 100
                </progress> : <div className="h-2 rounded-full bg-green-light" aria-hidden="true" />}
                {domain && (domain.explanation || Object.keys(domain.criteria ?? {}).length > 0 || domain.missingInformation?.length > 0 || domain.suggestedQuestions?.length > 0) && (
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
                )}
              </div>
            ))}
          </div>
        </Card>
      </div>
    </>
  );
}
