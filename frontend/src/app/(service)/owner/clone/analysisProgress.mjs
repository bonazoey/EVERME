// 단일 원의 두 영역은 12시에서 반대 방향으로 시작하며 실제 정산 항목만 채운다.
export function analysisProgress(job) {
    const analysis = job?.analysis ?? {};
    const assessment = job?.assessment ?? {};
    const total = (analysis.total ?? 0) + (assessment.total ?? 0);
    const unit = total > 0 ? 100 / total : 0;
    const lane = (value, direction) => ({
        direction,
        extent: (value.total ?? 0) * unit,
        completed: Math.min(value.total ?? 0, value.completed ?? 0) * unit,
        other: Math.min(Math.max(0, (value.total ?? 0) - (value.completed ?? 0)), (value.failed ?? 0) + (value.skipped ?? 0)) * unit,
    });
    const label = `분석 ${analysis.completed ?? 0}/${analysis.total ?? 0} · 평가 ${assessment.completed ?? 0}/${assessment.total ?? 0}`;
    const failed = (analysis.failed ?? 0) + (assessment.failed ?? 0);
    const skipped = (analysis.skipped ?? 0) + (assessment.skipped ?? 0);
    return {
        analysis: lane(analysis, "counterclockwise"),
        assessment: lane(assessment, "clockwise"),
        label: `${label}${failed ? ` · 실패 ${failed}` : ""}${skipped ? ` · 건너뜀 ${skipped}` : ""}${job?.status === "failed" ? " · 중단됨, 다시 시도 가능" : ""}`,
    };
}
