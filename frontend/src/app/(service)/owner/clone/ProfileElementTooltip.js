"use client";

import { useId, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";

// 기존 분석의 서술형 종결어미만 바꾸고 인용한 발언은 그대로 보존한다.
function formatReason(reason) {
    if (!reason) return "저장된 판단 이유가 없어요.";
    const endings = [
        [/하였다$/, "했어요"], [/했다$/, "했어요"], [/됐다$/, "됐어요"],
        [/한다$/, "해요"], [/된다$/, "돼요"], [/않는다$/, "않아요"],
        [/이다$/, "이에요"], [/였다$/, "였어요"], [/었다$/, "었어요"], [/았다$/, "았어요"],
        [/있다$/, "있어요"], [/없다$/, "없어요"], [/같다$/, "같아요"],
        [/높다$/, "높아요"], [/낮다$/, "낮아요"], [/크다$/, "커요"], [/보인다$/, "보여요"],
    ];
    return reason.replace(/“[^”]*”|「[^」]*」|"[^"]*"|([^.!?\n]+)([.!?]+|$)/g, (match, sentence, punctuation) => {
        if (sentence === undefined) return match;
        for (const [pattern, replacement] of endings) {
            if (pattern.test(sentence)) return sentence.replace(pattern, replacement) + punctuation;
        }
        return match;
    });
}

// 그래프의 판단 근거를 포인터 옆에 표시하고 화면 가장자리에서는 위치를 보정한다.
export default function ProfileElementTooltip({ element, text, children }) {
    const id = useId();
    const tooltipRef = useRef(null);
    const focusedRef = useRef(false);
    const [anchor, setAnchor] = useState(null);
    const [position, setPosition] = useState(null);
    const open = anchor !== null;

    useLayoutEffect(() => {
        if (!anchor) return;
        const bounds = tooltipRef.current.getBoundingClientRect();
        const top = anchor.y + 16 + bounds.height > window.innerHeight - 8
            ? anchor.y - bounds.height - 16 : anchor.y + 16;
        setPosition({
            left: Math.max(8, Math.min(anchor.x + 16, window.innerWidth - bounds.width - 8)),
            top: Math.max(8, Math.min(top, window.innerHeight - bounds.height - 8)),
        });
    }, [anchor]);

    useLayoutEffect(() => {
        if (!open) return;
        const close = (event) => {
            if (tooltipRef.current?.contains(event.target)) return;
            focusedRef.current = false;
            setAnchor(null);
        };
        window.addEventListener("scroll", close, true);
        window.addEventListener("resize", close);
        return () => {
            window.removeEventListener("scroll", close, true);
            window.removeEventListener("resize", close);
        };
    }, [open]);

    function follow(event) {
        if (event.pointerType !== "touch") setAnchor({ x: event.clientX, y: event.clientY });
    }

    return <div className="relative min-w-0 rounded-lg px-2 text-center focus-visible:outline-2 focus-visible:outline-green"
        tabIndex={0} aria-label={`${element.label}: ${text}`} aria-describedby={anchor ? id : undefined}
        onPointerEnter={follow} onPointerMove={follow}
        onPointerLeave={(event) => {
            if (focusedRef.current) {
                const bounds = event.currentTarget.getBoundingClientRect();
                setAnchor({ x: bounds.right, y: bounds.top });
            } else setAnchor(null);
        }}
        onFocus={(event) => {
            focusedRef.current = true;
            const bounds = event.currentTarget.getBoundingClientRect();
            setAnchor({ x: bounds.right, y: bounds.top });
        }}
        onBlur={() => { focusedRef.current = false; setAnchor(null); }}
        onKeyDown={(event) => { if (event.key === "Escape") setAnchor(null); }}>
        {children}
        {anchor && createPortal(
            <div id={id} ref={tooltipRef} role="tooltip"
                className="pointer-events-auto fixed z-[100] flex w-96 max-w-[calc(100vw-16px)] flex-col gap-2 overflow-y-auto overscroll-contain rounded-xl border border-line bg-white px-4 py-3 text-left text-[12px] leading-5 text-ink shadow-lg break-words"
                onPointerMove={(event) => event.stopPropagation()}
                style={{ ...position, visibility: position ? "visible" : "hidden", maxHeight: "min(480px, calc(100dvh - 16px))" }}>
                <div className="flex items-start justify-between gap-3">
                    <strong className="text-green">{element.label}</strong>
                    <span className="shrink-0 font-semibold tabular-nums">{text}</span>
                </div>
                <div className="border-t border-line pt-2">
                    <span className="font-semibold">최근 반영한 판단 이유</span>
                    <p className="m-0 mt-1 whitespace-pre-wrap text-muted">{formatReason(element.reason)}</p>
                </div>
                <div className="border-t border-line pt-2">
                    <span className="font-semibold">근거가 된 내 발언</span>
                    {element.evidence?.length > 0 ? element.evidence.map((source) =>
                        <blockquote key={source.messageId} className="mx-0 my-2 border-l-2 border-green pl-3 whitespace-pre-wrap text-muted">{source.text}</blockquote>
                    ) : <p className="m-0 mt-1 text-muted">현재 조회할 수 있는 근거 발언이 없어요.</p>}
                </div>
            </div>, document.body,
        )}
    </div>;
}
