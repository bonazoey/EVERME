"use client";

import { useId, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { analysisProgress } from "./analysisProgress.mjs";

// 비활성화된 실행 버튼도 감싸서 포인터 이동과 키보드 포커스에 진행 상태를 제공한다.
export default function AnalysisProgressTooltip({ job, children }) {
    const id = useId();
    const tooltipRef = useRef(null);
    const focusedRef = useRef(false);
    const [position, setPosition] = useState(null);
    const label = analysisProgress(job).label;

    function place(x, y) {
        const width = tooltipRef.current?.offsetWidth ?? Math.min(208, window.innerWidth - 16);
        const height = tooltipRef.current?.offsetHeight ?? 88;
        const left = x + 16;
        const top = y + 16 + height > window.innerHeight - 8 ? y - height - 16 : y + 16;
        setPosition({
            left: Math.max(8, Math.min(left, window.innerWidth - width - 8)),
            top: Math.max(8, Math.min(top, window.innerHeight - height - 8)),
        });
    }

    return <span className="inline-flex shrink-0" aria-describedby={job?.jobId && position ? id : undefined}
        onPointerEnter={(event) => { if (event.pointerType !== "touch") place(event.clientX, event.clientY); }}
        onPointerMove={(event) => { if (event.pointerType !== "touch") place(event.clientX, event.clientY); }}
        onPointerLeave={(event) => {
            if (focusedRef.current) {
                const bounds = event.currentTarget.getBoundingClientRect();
                place(bounds.right, bounds.bottom);
            } else setPosition(null);
        }}
        onFocus={(event) => {
            focusedRef.current = true;
            const bounds = event.currentTarget.getBoundingClientRect();
            place(bounds.right, bounds.bottom);
        }}
        onBlur={() => { focusedRef.current = false; setPosition(null); }}
        onKeyDown={(event) => { if (event.key === "Escape") setPosition(null); }}>
        {children}
        {job?.jobId && position && createPortal(
            <span id={id} ref={tooltipRef} role="tooltip" aria-label={label}
                className="pointer-events-none fixed z-[100] flex w-52 max-w-[calc(100vw-16px)] flex-col gap-2 rounded-xl border border-line bg-white px-4 py-3 text-[12px] leading-5 text-ink shadow-lg"
                style={position}>
                <span className="flex items-center gap-2.5">
                    <svg aria-hidden="true" width="10" height="10" viewBox="0 0 10 10" className="shrink-0">
                        <circle cx="5" cy="5" r="5" fill="var(--analysis-complete)" />
                    </svg>
                    <span>분석</span>
                    <span className="ml-auto font-semibold tabular-nums">{job.analysis?.completed ?? 0}/{job.analysis?.total ?? 0}</span>
                </span>
                <span className="flex items-center gap-2.5">
                    <svg aria-hidden="true" width="10" height="10" viewBox="0 0 10 10" className="shrink-0">
                        <circle cx="5" cy="5" r="5" fill="var(--assessment-complete)" />
                    </svg>
                    <span>평가</span>
                    <span className="ml-auto font-semibold tabular-nums">{job.assessment?.completed ?? 0}/{job.assessment?.total ?? 0}</span>
                </span>
                {job.status === "failed" && <span className="border-t border-line pt-2 text-muted">중단됨 · 다시 시도 가능</span>}
            </span>, document.body,
        )}
    </span>;
}
