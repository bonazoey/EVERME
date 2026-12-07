package com.example.everme.clone.service;

import com.example.everme.common.JsonUtils;
import com.example.everme.clone.dao.AnalysisJobDao;
import com.example.everme.conversation.dao.MessageDao;
import com.example.everme.conversation.dao.SessionDao;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.support.AnalysisSegment;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 브라우저 수명과 분리된 영속 작업. 두 레인은 서로 독립적인 임대와 순서를 가진다.
@Service
public class AnalysisJobService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisJobService.class);
    private static final int ANALYSIS_PAIRS = 20;
    private static final int MIN_ASSESSMENT_PAIRS = 20;
    private static final int MAX_ASSESSMENT_PAIRS = 100;
    private final AnalysisJobDao jobs;
    private final SessionDao sessions;
    private final MessageDao messages;
    private final AnalysisService analysis;
    private final AssessmentService assessments;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final ExecutorService models = Executors.newFixedThreadPool(4, Thread.ofVirtual().factory());
    private final Map<String, Lease> active = new ConcurrentHashMap<>();
    private volatile boolean stopping;

    private static final class Lease {
        private final Long jobId;
        private final UUID token = UUID.randomUUID();
        private Thread worker;
        private Lease(Long jobId) { this.jobId = jobId; }
    }

    public AnalysisJobService(AnalysisJobDao jobs, SessionDao sessions, MessageDao messages, AnalysisService analysis,
            AssessmentService assessments, ObjectMapper json, TransactionTemplate tx) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.messages = messages;
        this.analysis = analysis;
        this.assessments = assessments;
        this.json = json;
        this.tx = tx;
    }

    // 등록 시점의 대상을 고정하고 수동 재시도에 한해 실패 항목을 재개한다.
    public Map<String, Object> registerJob(String owner, boolean automatic) {
        if (!jobs.selectJobSchemaReady()) throw new ApiException(503,
                "분석 작업 스키마가 필요합니다. 신규 DB는 analysis-jobs.sql, 기존 분리 스키마는 analysis-jobs-merge-items.sql을 적용하세요.");
        Long id = tx.execute(status -> {
            if (jobs.selectOwnerForUpdate(owner) == null) throw new ApiException(404, "회원을 찾을 수 없습니다.");
            Map<String, Object> existing = jobs.selectActiveJob(owner);
            if (existing != null) {
                Long existingId = number(existing, "id");
                if (automatic) jobs.updateFollowUp(existingId);
                else if ("failed".equals(existing.get("status"))) jobs.updateResume(existingId);
                return existingId;
            }
            Map<String, Object> previous = jobs.selectLatestJob(owner);
            int remainder = previous == null ? assessments.countUnassessedPairs(owner) : integer(previous, "remainder");
            // 구버전에서 이미 반영한 대량 자료는 복원할 과거 스냅샷이 없으므로 현재 상태를 한 번 평가한다.
            boolean baseline = remainder >= MIN_ASSESSMENT_PAIRS;
            if (baseline) remainder = 0;
            List<Long> ids = new ArrayList<>();
            for (Map<String, Object> row : sessions.selectAllOwnerSessions(owner)) ids.add(number(row, "id"));
            List<AnalysisSegment> prepared = analysis.preparePendingSegments(owner, ids);
            int available = 0;
            for (AnalysisSegment segment : prepared) available += segment.getTurns().size();
            // 자동 분석은 기존처럼 완료된 20쌍까지만 고정하고, 수동 작업은 잔여 원문도 반영한다.
            int limit = automatic ? Math.max(0, (remainder + available) / ANALYSIS_PAIRS * ANALYSIS_PAIRS - remainder) : available;
            List<AnalysisSegment> segments = split(prepared, remainder, limit);
            int pairs = 0;
            for (AnalysisSegment segment : segments) pairs += segment.getTurns().size();
            int evaluationCount = assessmentCount(remainder + pairs) + (baseline ? 1 : 0);
            Long jobId = jobs.insertJob(owner, segments.size(), evaluationCount, remainder);
            int plannedPairs = remainder;
            for (int i = 0; i < segments.size(); i++) {
                AnalysisSegment segment = segments.get(i);
                plannedPairs += segment.getTurns().size();
                boolean boundary = plannedPairs == MAX_ASSESSMENT_PAIRS
                        || (i == segments.size() - 1 && plannedPairs >= MIN_ASSESSMENT_PAIRS);
                Map<String, Object> payload = new LinkedHashMap<>(encodeSegment(segment));
                // 경계를 원문 계획과 함께 저장해 재시작·재시도에도 같은 버전의 스냅샷을 만든다.
                payload.put("assessmentBoundary", boundary);
                jobs.insertAnalysisItem(jobId, i, JsonUtils.write(json, payload));
                if (boundary) plannedPairs = 0;
            }
            if (baseline) jobs.insertAssessmentItem(jobId, 0, JsonUtils.write(json, assessments.captureSnapshot(owner)));
            log.info("analysis_job_registered jobId={} analysisTotal={} assessmentTotal={} pairs={} remainder={}",
                    jobId, segments.size(), evaluationCount, pairs, remainder);
            return jobId;
        });
        return getJobStatus(owner, id);
    }

    // 최대 100쌍마다 평가하고 마지막 묶음은 20쌍 이상일 때만 평가한다.
    static int assessmentCount(int pairs) {
        return pairs / MAX_ASSESSMENT_PAIRS + (pairs % MAX_ASSESSMENT_PAIRS >= MIN_ASSESSMENT_PAIRS ? 1 : 0);
    }

    // 모델 분석은 최대 20쌍을 유지하며 평가의 100쌍 경계를 넘지 않도록 구간을 나눈다.
    static List<AnalysisSegment> split(List<AnalysisSegment> source, int remainder) {
        return split(source, remainder, Integer.MAX_VALUE);
    }

    private static List<AnalysisSegment> split(List<AnalysisSegment> source, int remainder, int limit) {
        List<AnalysisSegment> result = new ArrayList<>();
        int count = remainder;
        for (AnalysisSegment original : source) {
            for (int offset = 0; offset < original.getTurns().size() && limit > 0;) {
                int length = Math.min(Math.min(ANALYSIS_PAIRS, MAX_ASSESSMENT_PAIRS - count),
                        Math.min(limit, original.getTurns().size() - offset));
                List<Map<String, Object>> turns = new ArrayList<>(original.getTurns().subList(offset, offset + length));
                Set<String> ids = new HashSet<>();
                for (Map<String, Object> turn : turns) ids.add(turn.get("id").toString());
                List<Object> sources = new ArrayList<>();
                for (Object item : original.getSources()) if (ids.contains(JsonUtils.text(JsonUtils.path(item, "id")))) sources.add(item);
                result.add(new AnalysisSegment(original.getSessionId(), original.getStart() + offset,
                        original.getStart() + offset + length, turns, ids, sources));
                offset += length;
                count = (count + length) % MAX_ASSESSMENT_PAIRS;
                limit -= length;
            }
        }
        return result;
    }

    public Map<String, Object> getLatestJob(String owner) {
        if (!jobs.selectJobSchemaReady()) return Map.of();
        Map<String, Object> job = jobs.selectLatestJob(owner);
        return job == null ? Map.of() : getJobStatus(owner, number(job, "id"));
    }

    // 외부에는 원문·평가 입력·임대 토큰을 노출하지 않는다.
    public Map<String, Object> getJobStatus(String owner, Long id) {
        return tx.execute(s -> {
            jobs.selectOwnerForUpdate(owner);
            return readDetail(owner, id);
        });
    }

    private Map<String, Object> readDetail(String owner, Long id) {
        Map<String, Object> job = jobs.selectJob(id, owner);
        if (job == null) throw new ApiException(404, "작업을 찾을 수 없습니다.");
        Map<String, Object> counts = jobs.selectCounts(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("jobId", id.toString());
        result.put("status", job.get("status"));
        result.put("revision", number(job, "revision").toString());
        result.put("analysis", buildLaneProgress(job, counts, "analysis"));
        Map<String, Object> evaluation = buildLaneProgress(job, counts, "assessment");
        Map<String, Object> a = JsonUtils.map(result.get("analysis"));
        if (integer(a, "completed") + integer(a, "skipped") == integer(a, "total")) {
            int created = integer(counts, "assessment_created");
            evaluation.put("skipped", integer(evaluation, "skipped") + Math.max(0, integer(evaluation, "total") - created));
        }
        result.put("assessment", evaluation);
        return result;
    }

    private Map<String, Object> buildLaneProgress(Map<String, Object> job, Map<String, Object> counts, String lane) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("total", integer(job, lane + "_total"));
        for (String state : List.of("completed", "failed", "skipped")) value.put(state, integer(counts, lane + "_" + state));
        return value;
    }

    // 스키마 미적용 서버는 유료 작업을 시작하지 않는다. 재시작 후 만료된 임대를 다시 획득한다.
    @Scheduled(fixedDelay = 3000)
    public void dispatchPendingJobs() {
        if (stopping || !jobs.selectJobSchemaReady()) return;
        for (Map<String, Object> job : jobs.selectAllRunning()) {
            Long id = number(job, "id");
            String owner = job.get("owner_email").toString();
            launch(id, owner, false);
            launch(id, owner, true);
        }
    }

    @Scheduled(fixedDelay = 10000)
    public void renewActiveLeases() {
        for (Lease lease : active.values()) jobs.updateHeartbeat(lease.jobId, lease.token);
    }

    private void launch(Long id, String owner, boolean evaluation) {
        String key = id + (evaluation ? ":assessment" : ":analysis");
        Lease lease = new Lease(id);
        if (active.putIfAbsent(key, lease) != null) return;
        try {
            int claimed = evaluation ? jobs.updateClaimAssessment(id, lease.token) : jobs.updateClaimAnalysis(id, lease.token);
            if (claimed == 0) { active.remove(key, lease); return; }
            lease.worker = Thread.ofVirtual().name("analysis-job-" + key).unstarted(() -> {
                try {
                    if (evaluation) evaluate(owner, lease); else analyze(owner, lease);
                    completeJobIfReady(owner, lease);
                } catch (Exception failure) {
                    if (!stopping) {
                        tx.executeWithoutResult(s -> { requireCurrentLeaseForUpdate(owner, lease, evaluation); jobs.updateFailed(id); });
                        log.error("analysis_job_failed jobId={} lane={}", id, evaluation ? "assessment" : "analysis", failure);
                    }
                } finally {
                    jobs.updateRelease(id, lease.token);
                    active.remove(key, lease);
                }
            });
            lease.worker.start();
        } catch (RuntimeException failure) { active.remove(key, lease); throw failure; }
    }

    private void analyze(String owner, Lease lease) throws Exception {
        List<Map<String, Object>> items = jobs.selectAllAnalysisItems(lease.jobId);
        // 최대 네 개만 선행 생성한다. 프로필 반영은 항상 ordinal 순서이며 모델 결과는 즉시 영속화한다.
        for (int base = 0; base < items.size(); base += 4) {
            List<Future<?>> futures = new ArrayList<>();
            int end = Math.min(base + 4, items.size());
            for (int i = base; i < end; i++) {
                Map<String, Object> item = items.get(i);
                if (item.get("result_json") != null) continue;
                futures.add(models.submit(() -> {
                    try {
                        AnalysisSegment segment = decodeSegment(item.get("payload_json"));
                        Map<String, Object> result = analysis.analyzeSegment(segment);
                        tx.executeWithoutResult(s -> {
                            requireCurrentLeaseForUpdate(owner, lease, false);
                            jobs.updateAnalysisResult(number(item, "id"), JsonUtils.write(json, result));
                        });
                        item.put("result_json", JsonUtils.write(json, result));
                    } catch (RuntimeException failure) {
                        if (!stopping) tx.executeWithoutResult(s -> {
                            requireCurrentLeaseForUpdate(owner, lease, false);
                            jobs.updateAnalysisStatus(number(item, "id"), "failed", "analysis_failed");
                        });
                        throw failure;
                    }
                }));
            }
            try {
                for (Future<?> future : futures) future.get();
                for (int i = base; i < end; i++) {
                    Map<String, Object> item = items.get(i);
                    try {
                        if (!applyAnalysisItem(owner, lease, item)) return;
                    }
                    catch (RuntimeException failure) {
                        tx.executeWithoutResult(s -> { requireCurrentLeaseForUpdate(owner, lease, false); jobs.updateAnalysisStatus(number(item, "id"), "failed", "apply_failed"); });
                        throw failure;
                    }
                }
            } finally {
                for (Future<?> future : futures) if (!future.isDone()) future.cancel(true);
            }
        }
    }

    private boolean applyAnalysisItem(String owner, Lease lease, Map<String, Object> item) {
        return Boolean.TRUE.equals(tx.execute(s -> {
            Map<String, Object> job = requireCurrentLeaseForUpdate(owner, lease, false);
            if (!"running".equals(job.get("status"))) throw ApiException.conflict("작업이 중단되었습니다.");
            AnalysisSegment segment = decodeSegment(item.get("payload_json"));
            Map<String, Object> session = sessions.selectOwnerSession(owner, segment.getSessionId());
            boolean valid = session != null;
            List<Map<String, Object>> current = valid ? messages.selectAllSessionMessages(segment.getSessionId()) : List.of();
            if (segment.getEnd() > current.size()) valid = false;
            if (valid) {
                for (int i = 0; i < segment.getTurns().size(); i++) {
                    Map<String, Object> before = segment.getTurns().get(i), now = current.get(segment.getStart() + i);
                    if (!before.get("id").toString().equals(now.get("id").toString()) || !before.get("user_text").equals(now.get("user_text"))) valid = false;
                }
            }
            boolean applied = valid && analysis.applySegment(owner, segment, JsonUtils.parseMap(json, item.get("result_json")));
            jobs.updateAnalysisStatus(number(item, "id"), applied ? "completed" : "skipped", applied ? null : "source_changed_or_already_applied");
            int remainder = integer(job, "remainder") + (applied ? segment.getTurns().size() : 0);
            Map<String, Object> payload = JsonUtils.parseMap(json, item.get("payload_json"));
            // 기존 등록 작업은 원래의 20쌍 계획을 유지하고 새 작업부터 20~100쌍 묶음을 적용한다.
            boolean legacy = !payload.containsKey("assessmentBoundary");
            boolean boundary = legacy || Boolean.TRUE.equals(payload.get("assessmentBoundary"));
            if (applied && boundary && remainder >= MIN_ASSESSMENT_PAIRS) {
                Map<String, Object> counts = jobs.selectCounts(lease.jobId);
                jobs.insertAssessmentItem(lease.jobId, integer(counts, "assessment_created"), JsonUtils.write(json, assessments.captureSnapshot(owner)));
                log.info("assessment_job_queued jobId={} pairs={} policy={}", lease.jobId,
                        legacy ? MIN_ASSESSMENT_PAIRS : remainder, legacy ? "legacy_twenty_pairs" : "twenty_to_hundred_pairs");
                remainder = legacy ? remainder - MIN_ASSESSMENT_PAIRS : 0;
            }
            jobs.updateRemainder(lease.jobId, remainder);
            log.info("analysis_job_applied jobId={} ordinal={} outcome={} remainder={}", lease.jobId, item.get("ordinal"), applied ? "completed" : "skipped", remainder);
            if (!applied) {
                // 변경된 원문에 맞춰 경계를 다시 계산해야 하므로 기존 계획을 계속 적용하지 않는다.
                jobs.updateRemainingSkipped(lease.jobId);
                log.warn("analysis_job_replan_required jobId={} reason=source_changed_or_already_applied", lease.jobId);
            }
            return applied;
        }));
    }

    private void evaluate(String owner, Lease lease) {
        for (Map<String, Object> item : jobs.selectAllAssessmentItems(lease.jobId)) {
            if ("failed".equals(item.get("status"))) return;
            Long itemId = number(item, "id");
            try {
                Map<String, Object> snapshot = JsonUtils.parseMap(json, item.get("snapshot_json"));
                // LLM 중에는 잠금을 유지하지 않고 저장 직전 임대 소유권을 다시 확인한다.
                if (jobs.selectAssessmentId(itemId) == null) {
                    assessments.evaluateAndSaveSnapshot(owner, snapshot, itemId, () -> requireCurrentLeaseForUpdate(owner, lease, true));
                }
                tx.executeWithoutResult(s -> { requireCurrentLeaseForUpdate(owner, lease, true); jobs.updateAssessmentStatus(itemId, "completed", null); });
                log.info("assessment_job_completed jobId={} itemId={}", lease.jobId, itemId);
            } catch (RuntimeException failure) {
                tx.executeWithoutResult(s -> { requireCurrentLeaseForUpdate(owner, lease, true); jobs.updateAssessmentStatus(itemId, "failed", "assessment_failed"); });
                throw failure;
            }
        }
    }

    // 모든 쓰기는 회원 → 작업 순으로 잠그고 토큰을 검사해 만료된 실행자의 저장을 차단한다.
    private Map<String, Object> requireCurrentLeaseForUpdate(String owner, Lease lease, boolean evaluation) {
        jobs.selectOwnerForUpdate(owner);
        Map<String, Object> job = jobs.selectJobForUpdate(lease.jobId);
        String lane = evaluation ? "assessment" : "analysis";
        if (job == null || !lease.token.equals(job.get(lane + "_token")) || !Boolean.TRUE.equals(job.get(lane + "_live"))) {
            throw ApiException.conflict("작업 임대가 변경되었습니다.");
        }
        return job;
    }

    private void completeJobIfReady(String owner, Lease lease) {
        tx.executeWithoutResult(s -> {
            jobs.selectOwnerForUpdate(owner);
            Map<String, Object> job = jobs.selectJobForUpdate(lease.jobId);
            if (jobs.updateCompleted(lease.jobId) == 1) {
                log.info("analysis_job_completed jobId={}", lease.jobId);
                if (Boolean.TRUE.equals(job.get("follow_up"))) registerJob(owner, true);
            }
        });
    }

    private Map<String, Object> encodeSegment(AnalysisSegment segment) {
        return Map.of("sessionId", segment.getSessionId(), "start", segment.getStart(), "end", segment.getEnd(),
                "turns", segment.getTurns(), "sources", segment.getSources());
    }

    private AnalysisSegment decodeSegment(Object payload) {
        Map<String, Object> value = JsonUtils.parseMap(json, payload);
        List<Map<String, Object>> turns = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object turn : JsonUtils.list(value.get("turns"))) {
            turns.add(JsonUtils.map(turn));
            ids.add(JsonUtils.text(JsonUtils.path(turn, "id")));
        }
        return new AnalysisSegment(number(value, "sessionId"), integer(value, "start"), integer(value, "end"), turns, ids, JsonUtils.list(value.get("sources")));
    }

    private static Long number(Map<String, Object> value, String key) { return ((Number) value.get(key)).longValue(); }
    private static int integer(Map<String, Object> value, String key) { return value.get(key) instanceof Number n ? n.intValue() : 0; }

    @PreDestroy
    public void close() {
        stopping = true;
        for (Lease lease : active.values()) if (lease.worker != null) lease.worker.interrupt();
        models.shutdownNow();
    }
}
