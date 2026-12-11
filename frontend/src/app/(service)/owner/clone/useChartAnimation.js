"use client";

import { useEffect, useMemo, useState } from "react";

// 도형과 숫자를 같은 프레임으로 갱신하며 그래프마다 시작 시점과 속도를 달리한다.
export default function useChartAnimation(values, replayKey, baseDuration = 1000) {
    const signature = JSON.stringify(values);
    const targets = useMemo(() => JSON.parse(signature), [signature]);
    const key = `${replayKey}:${signature}:${baseDuration}`;
    const [frame, setFrame] = useState(null);

    useEffect(() => {
        const preference = window.matchMedia("(prefers-reduced-motion: reduce)");
        let request;
        let start;
        let cancelled = false;
        const finish = () => {
            cancelAnimationFrame(request);
            if (!cancelled) setFrame({ key, values: targets });
        };
        const onPreferenceChange = () => {
            if (preference.matches) finish();
        };
        function tick(now) {
            if (cancelled) return;
            if (preference.matches) { finish(); return; }
            start ??= now;
            let complete = true;
            const next = targets.map((target, index) => {
                const delay = (index % 5) * 55;
                const duration = baseDuration + (index * 173) % 650;
                const progress = Math.max(0, Math.min(1, (now - start - delay) / duration));
                if (progress < 1) complete = false;
                return target * (1 - (1 - progress) ** 3);
            });
            setFrame({ key, values: complete ? targets : next });
            if (!complete) request = requestAnimationFrame(tick);
        }
        request = requestAnimationFrame(tick);
        preference.addEventListener("change", onPreferenceChange);
        return () => {
            cancelled = true;
            cancelAnimationFrame(request);
            preference.removeEventListener("change", onPreferenceChange);
        };
    }, [key, targets, baseDuration]);

    return frame?.key === key ? frame.values : targets.map(() => 0);
}
