"use client";

import { createContext, useContext, useEffect, useRef, useState } from "react";
import { AuthContext } from "./AuthContext";
import { streamMyAnalysis } from "@/app/apis/profileApi";

const AnalysisRefreshContext = createContext(null);

export function AnalysisRefreshProvider({ children }) {
  const { jwt, authRevision } = useContext(AuthContext);
  return <MemberAnalysisRefreshProvider key={`${authRevision}:${Boolean(jwt)}`} jwt={jwt}>{children}</MemberAnalysisRefreshProvider>;
}

// 페이지 이동과 무관하게 요청을 유지하고, 로그아웃하거나 서비스 화면을 벗어나면 중단한다.
function MemberAnalysisRefreshProvider({ children, jwt }) {
  const [refreshing, setRefreshing] = useState(false);
  const [refreshProgress, setRefreshProgress] = useState(null);
  const [refreshNotice, setRefreshNotice] = useState(null);
  const [refreshVersion, setRefreshVersion] = useState(0);
  const [visualProgress, setVisualProgress] = useState(0);
  const requestRef = useRef(null);
  const visualTimerRef = useRef(null);
  useEffect(() => () => {
    requestRef.current?.abort();
    clearInterval(visualTimerRef.current);
  }, []);

  async function refreshAnalysis() {
    if (!jwt || requestRef.current) return;
    const controller = new AbortController();
    requestRef.current = controller;
    setRefreshing(true);
    setRefreshProgress(null);
    setVisualProgress(0);
    setRefreshNotice(null);
    const visualStartedAt = performance.now();
    visualTimerRef.current = setInterval(() => {
      const fraction = Math.min(1, (performance.now() - visualStartedAt) / 20_000);
      setVisualProgress(fraction);
      if (fraction === 1) clearInterval(visualTimerRef.current);
    }, 100);
    try {
      const data = await streamMyAnalysis(jwt, controller.signal, (progress) => {
        setRefreshProgress(progress);
        if (progress.stage === "complete") {
          clearInterval(visualTimerRef.current);
          setVisualProgress(1);
        }
      });
      if (controller.signal.aborted) return;
      const failed = data.failedSessions > 0 || data.assessmentFailed;
      setRefreshNotice({ jwt, error: failed, text: failed ? "일부 실패 · 다시 시도해 주세요" : "분석 완료" });
      setRefreshVersion((version) => version + 1);
    } catch (failure) {
      if (!controller.signal.aborted) {
        setRefreshNotice({ jwt, error: true, text: failure.message });
      }
    } finally {
      clearInterval(visualTimerRef.current);
      requestRef.current = null;
      if (!controller.signal.aborted) setRefreshing(false);
    }
  }

  // 서버 작업 n+1개에 20초짜리 시각적 진행 한 칸을 더한다. 실제 완료 전에는 100%를 표시하지 않는다.
  const refreshPercent = refreshProgress?.stage === "complete" ? 100
    : refreshProgress?.total > 0
      ? Math.min(99.9, (refreshProgress.completed + visualProgress) / (refreshProgress.total + 1) * 100) : 0;

  return <AnalysisRefreshContext.Provider value={{ refreshing, refreshPercent, refreshNotice, refreshVersion, refreshAnalysis }}>
    {children}
  </AnalysisRefreshContext.Provider>;
}

export function useAnalysisRefresh() {
  return useContext(AnalysisRefreshContext);
}
