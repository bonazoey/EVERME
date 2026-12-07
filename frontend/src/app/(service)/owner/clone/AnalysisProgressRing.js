import { analysisProgress } from "./analysisProgress.mjs";

export default function AnalysisProgressRing({ job }) {
    const progress = analysisProgress(job);
    return <svg viewBox="0 0 32 32" className="absolute inset-0 size-full"
        role="img" aria-label={progress.label}>
        {["analysis", "assessment"].map((name) => {
            const lane = progress[name];
            const transform = name === "analysis"
                ? "translate(32 0) scale(-1 1) rotate(-90 16 16)" : "rotate(-90 16 16)";
            const circle = { cx: 16, cy: 16, r: 13.5, fill: "none", strokeWidth: 4, pathLength: 100, transform };
            return <g key={name}>
                {lane.extent > 0 && <circle {...circle} strokeDasharray={`${lane.extent} ${100 - lane.extent}`}
                    stroke={name === "analysis" ? "var(--analysis-range, #d5e4db)" : "var(--assessment-range, #d7e1ed)"} />}
                {lane.completed > 0 && <circle {...circle} strokeDasharray={`${lane.completed} ${100 - lane.completed}`}
                    stroke={name === "analysis" ? "var(--analysis-complete, #00a84f)" : "var(--assessment-complete, #1769ff)"} />}
                {lane.other > 0 && <circle {...circle} strokeDashoffset={-lane.completed}
                    strokeDasharray={`${lane.other} ${100 - lane.other}`} stroke="var(--muted, #526d5b)" />}
            </g>;
        })}
    </svg>;
}
