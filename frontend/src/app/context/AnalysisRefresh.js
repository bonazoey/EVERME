"use client";

import { createContext, useContext, useEffect, useRef, useState } from "react";
import { AuthContext } from "./AuthContext";
import { getCurrentAnalysisJob, refreshMyAnalysis, subscribeAnalysisJob } from "@/app/apis/profileApi";

const AnalysisRefreshContext = createContext(null);

export function AnalysisRefreshProvider({ children }) {
    const { jwt, authRevision } = useContext(AuthContext);
    return <MemberAnalysisRefreshProvider key={`${authRevision}:${Boolean(jwt)}`} jwt={jwt}>{children}</MemberAnalysisRefreshProvider>;
}

// 구독은 화면 수명에 따르지만 서버 작업은 연결 종료와 무관하게 유지된다.
function MemberAnalysisRefreshProvider({ children, jwt }) {
    const [refreshProgress, setRefreshProgress] = useState(null);
    const [submitting, setSubmitting] = useState(false);
    const [refreshVersion, setRefreshVersion] = useState(0);
    const requestRef = useRef(false);
    const observedRef = useRef("");
    const latestRef = useRef(null);
    const jobId = refreshProgress?.jobId;
    const running = refreshProgress?.status === "running";

    function receive(job) {
        if (!job?.jobId) return;
        const latest = latestRef.current;
        if (latest && (BigInt(job.jobId) < BigInt(latest.jobId)
            || (job.jobId === latest.jobId && BigInt(job.revision ?? 0) < BigInt(latest.revision ?? 0)))) return;
        latestRef.current = job;
        setRefreshProgress(job);
        const version = `${job.jobId}:${job.status}:${job.assessment.completed}`;
        if (observedRef.current !== version) {
            observedRef.current = version;
            setRefreshVersion((value) => value + 1);
            console.info("[analysis refresh] state", job);
        }
    }

    useEffect(() => {
        if (!jwt) return;
        const controller = new AbortController();
        let timer;
        async function restore() {
            try {
                const { data } = await getCurrentAnalysisJob(jwt, controller.signal);
                if (!controller.signal.aborted) receive(data);
            } catch (error) {
                if (!controller.signal.aborted) console.error("[analysis refresh] restore failed", error);
            } finally {
                if (!controller.signal.aborted) timer = setTimeout(restore, 5000);
            }
        }
        void restore();
        return () => { controller.abort(); clearTimeout(timer); };
    }, [jwt]);

    useEffect(() => {
        if (!jwt || !jobId || !running) return;
        const controller = new AbortController();
        let timer;
        async function connect() {
            try {
                const result = await subscribeAnalysisJob(jwt, jobId, controller.signal, receive);
                if (!controller.signal.aborted) receive(result);
            } catch (error) {
                if (!controller.signal.aborted) {
                    console.error("[analysis refresh] subscription interrupted; reconnecting", error);
                    timer = setTimeout(connect, 3000);
                }
            }
        }
        void connect();
        return () => { controller.abort(); clearTimeout(timer); };
    }, [jwt, jobId, running]);

    async function refreshAnalysis() {
        if (!jwt || requestRef.current) return;
        requestRef.current = true;
        setSubmitting(true);
        try {
            console.info("[analysis refresh] registering");
            const { data } = await refreshMyAnalysis(jwt);
            receive(data);
        } catch (error) {
            console.error("[analysis refresh] registration failed", error);
        } finally {
            requestRef.current = false;
            setSubmitting(false);
        }
    }

    return <AnalysisRefreshContext.Provider value={{
        refreshing: submitting || running, refreshProgress, refreshVersion, refreshAnalysis,
    }}>{children}</AnalysisRefreshContext.Provider>;
}

export function useAnalysisRefresh() {
    return useContext(AnalysisRefreshContext);
}
