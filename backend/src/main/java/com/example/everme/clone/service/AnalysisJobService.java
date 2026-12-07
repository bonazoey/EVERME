package com.example.everme.clone.service;

import com.example.everme.common.JsonUtils;
import com.example.everme.clone.dao.AnalysisJobDao;
import com.example.everme.clone.entity.AnalysisJobs;
import com.example.everme.clone.entity.AnalysisJobItems;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

// 브라우저를 닫아도 분석·평가는 계속된다. 각 작업의 실행 권한과 처리 순서를 따로 관리한다.
@Service
public class AnalysisJobService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisJobService.class);
    private static final int ANALYSIS_PAIRS = 20; // 분석은 원문 대화 20쌍씩 진행
    private static final int MIN_ASSESSMENT_PAIRS = 20; // 평가는 원문 분석이 최소 20쌍 쌓이면 진행
    private static final int MAX_ASSESSMENT_PAIRS = 100; // 평가는 원문 분석 최대 100쌍 까지 한 번에 진행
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

    // 작업 ID, 실행 권한을 확인할 토큰, 작업을 수행하는 스레드를 함께 보관한다.
    private static final class Lease {
        private final Long jobId;
        private final UUID token = UUID.randomUUID();
        private Thread worker;
        private Lease(Long jobId) {
            this.jobId = jobId;
        }
    }

    public AnalysisJobService(AnalysisJobDao jobs, SessionDao sessions, MessageDao messages, AnalysisService analysis, AssessmentService assessments, ObjectMapper json, TransactionTemplate tx) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.messages = messages;
        this.analysis = analysis;
        this.assessments = assessments;
        this.json = json;
        this.tx = tx;
    }

    // 분석할 대화를 등록할 때 정한다. 실패한 작업은 사용자가 다시 요청하면 재개한다.
    public Map<String, Object> registerJob(String email) {
        // 회원 확인부터 작업 등록까지 함께 처리한다. 중간에 실패하면 DB 변경을 취소한다.
        Long id = tx.execute(status -> {
            // 같은 회원의 요청이 동시에 작업을 등록하지 않도록 회원 행을 잠근다.
            if (jobs.selectOwnerForUpdate(email) == null){
                throw new ApiException(404, "회원을 찾을 수 없습니다.");
            }
            AnalysisJobs existing = jobs.selectIncompleteJob(email); // 완료되지 않은 작업이 있는지 확인
            // 작업이 남았으면 재개
            if (existing != null) {
                Long existingId = existing.getId();
                Map<String, Object> lockedJob = jobs.selectJobForUpdate(existingId);
                // 실패한 작업은 분석·평가 양쪽의 실행 권한이 만료됐거나 해제된 경우에만 재개한다.
                if ("failed".equals(lockedJob.get("status"))
                        && !Boolean.TRUE.equals(lockedJob.get("analysis_live"))
                        && !Boolean.TRUE.equals(lockedJob.get("assessment_live"))) {
                    jobs.updateResume(existingId); // 실패 항목은 pending, 전체 작업은 running으로 되돌린다.
                }
                return existingId;
            }
            // 분석은 했지만 아직 평가 항목에 포함하지 않은 대화 쌍 수를 이어받는다.
            AnalysisJobs prevJob = jobs.selectLatestJob(email);
            // 첫 작업이면 기존 분석·평가 기록에서 계산하고, 이전 작업이 있으면 저장된 이월값을 쓴다.
            int remainder = prevJob == null ? assessments.countUnassessedPairs(email) : prevJob.getRemainder();
            boolean baseline = remainder >= MIN_ASSESSMENT_PAIRS; // 구버전에서 처리한 자료는 당시 프로필을 복원할 수 없어 현재 프로필로 한 번 평가한다.
            // 남은 분석 쌍이 20쌍 보다 많으면 0으로..
            if (baseline)
                remainder = 0;
            List<Long> ids = new ArrayList<>();
            // 회원의 모든 세션id를 담는다.
            for (Map<String, Object> row : sessions.selectAllOwnerSessions(email))
                ids.add(getLongValue(row, "id"));
            List<AnalysisSegment> prepared = analysis.preparePendingSegments(email, ids);
            // 남은 원문까지 최대 20쌍씩 나누고, 누적 100쌍 평가 시점을 넘지 않도록 맞춘다.
            List<AnalysisSegment> segments = splitAnalysisSegments(prepared, remainder);
            // 이번 분석 대상의 총 대화 쌍 수와 예상 평가 횟수를 계산한다.
            int pairs = 0;
            for (AnalysisSegment segment : segments)
                pairs += segment.getTurns().size();
            int evaluationCount = assessmentCount(remainder + pairs) + (baseline ? 1 : 0);
            // 전체 작업을 만들고, 각 분석 구간을 처리 순서대로 저장한다.
            Long jobId = jobs.insertJob(email, segments.size(), evaluationCount, remainder);
            int plannedPairs = remainder;
            for (int i = 0; i < segments.size(); i++) {
                AnalysisSegment segment = segments.get(i);
                plannedPairs += segment.getTurns().size();
                // 누적 100쌍이 되거나 마지막에 20쌍 이상 남으면 이 구간 반영 후 평가한다.
                boolean boundary = plannedPairs == MAX_ASSESSMENT_PAIRS || (i == segments.size() - 1 && plannedPairs >= MIN_ASSESSMENT_PAIRS);
                Map<String, Object> payload = new LinkedHashMap<>(encodeSegment(segment));
                // 재시도해도 같은 구간에서 평가하도록 입력에 표시해 둔다.
                payload.put("assessmentBoundary", boundary);
                jobs.insertAnalysisItem(jobId, i, JsonUtils.write(json, payload));
                // 다음 평가 묶음은 다시 0쌍부터 센다.
                if (boundary)
                    plannedPairs = 0;
            }
            if (baseline)
                jobs.insertAssessmentItem(jobId, 0, JsonUtils.write(json, assessments.captureSnapshot(email)));
            log.info("analysis_job_registered jobId={} analysisTotal={} assessmentTotal={} pairs={} remainder={}",
                    jobId, segments.size(), evaluationCount, pairs, remainder);
            return jobId;
        });
        // DB 저장이 커밋된 뒤 분석과 대기 중인 평가를 시작한다.
        afterCommit(() -> {
            launch(id, email, false);
            launchPendingAssessment(id, email);
        });
        // AI 처리가 끝날 때까지 기다리지 않고 작업 ID와 현재 진행 상태를 반환한다.
        return getJobStatus(email, id);
    }

    // 100쌍마다 평가한다. 남은 대화는 20쌍 이상일 때 평가한다.
    static int assessmentCount(int pairs) {
        return pairs / MAX_ASSESSMENT_PAIRS + (pairs % MAX_ASSESSMENT_PAIRS >= MIN_ASSESSMENT_PAIRS ? 1 : 0);
    }

    // 분석은 최대 20쌍씩 나누되, 100쌍마다 평가할 수 있도록 구간을 맞춘다.
    static List<AnalysisSegment> splitAnalysisSegments(List<AnalysisSegment> source, int remainder) {
        return splitAnalysisSegments(source, remainder, Integer.MAX_VALUE);
    }

    private static List<AnalysisSegment> splitAnalysisSegments(List<AnalysisSegment> source, int remainder, int limit) {
        List<AnalysisSegment> result = new ArrayList<>();
        int count = remainder;
        for (AnalysisSegment original : source) {
            for (int offset = 0; offset < original.getTurns().size() && limit > 0;) {
                int length = Math.min(Math.min(ANALYSIS_PAIRS, MAX_ASSESSMENT_PAIRS - count),
                        Math.min(limit, original.getTurns().size() - offset));
                List<Map<String, Object>> turns = new ArrayList<>(original.getTurns().subList(offset, offset + length));
                Set<String> ids = new HashSet<>();
                for (Map<String, Object> turn : turns)
                    ids.add(turn.get("id").toString());
                List<Object> sources = new ArrayList<>();
                for (Object item : original.getSources())
                    if (ids.contains(JsonUtils.text(JsonUtils.path(item, "id"))))
                        sources.add(item);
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
        AnalysisJobs job = jobs.selectLatestJob(owner);
        return job == null ? Map.of() : getJobStatus(owner, job.getId());
    }

    // 응답에는 진행 상태만 담고, 대화 원문·평가 입력·실행 권한 토큰은 제외한다.
    public Map<String, Object> getJobStatus(String owner, Long id) {
        return tx.execute(s -> {
            jobs.selectOwnerForUpdate(owner);
            return readDetail(owner, id);
        });
    }

    private Map<String, Object> readDetail(String owner, Long id) {
        Map<String, Object> job = jobs.selectJob(id, owner);
        if (job == null)
            throw new ApiException(404, "작업을 찾을 수 없습니다.");
        Map<String, Object> counts = jobs.selectCounts(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("jobId", id.toString());
        result.put("status", job.get("status"));
        result.put("resumable", "running".equals(job.get("status")) && Boolean.TRUE.equals(job.get("resumable")));
        result.put("revision", getLongValue(job, "revision").toString());
        result.put("analysis", buildLaneProgress(job, counts, "analysis"));
        Map<String, Object> evaluation = buildLaneProgress(job, counts, "assessment");
        Map<String, Object> a = JsonUtils.map(result.get("analysis"));
        if (integer(a, "completed") + integer(a, "skipped") == integer(a, "total")) {
            int created = integer(counts, "assessment_created");
            evaluation.put("skipped",
                    integer(evaluation, "skipped") + Math.max(0, integer(evaluation, "total") - created));
        }
        result.put("assessment", evaluation);
        return result;
    }

    private Map<String, Object> buildLaneProgress(Map<String, Object> job, Map<String, Object> counts, String lane) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("total", integer(job, lane + "_total"));
        for (String state : List.of("completed", "failed", "skipped"))
            value.put(state, integer(counts, lane + "_" + state));
        return value;
    }

    // 버튼 요청이나 분석 결과 저장 후에만 실행한다. 시작 트랜잭션이 롤백되면 실행하지 않는다.
    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    Thread.ofVirtual().name("analysis-job-start").start(action);
                }
            });
        } else {
            action.run();
        }
    }

    private synchronized void launchPendingAssessment(Long id, String owner) {
        if (stopping || active.containsKey(id + ":assessment")) return;
        Map<String, Object> job = jobs.selectJob(id, owner);
        if (job != null && "running".equals(job.get("status"))
                && !jobs.selectAllAssessmentItems(id).isEmpty()) {
            launch(id, owner, true);
        }
    }

    @Scheduled(fixedDelay = 10000)
    public void renewActiveLeases() {
        for (Lease lease : active.values())
            jobs.updateHeartbeat(lease.jobId, lease.token);
    }

    private void launch(Long id, String owner, boolean evaluation) {
        if (stopping) return;
        String key = id + (evaluation ? ":assessment" : ":analysis");
        Lease lease = new Lease(id);
        if (active.putIfAbsent(key, lease) != null)
            return;
        try {
            int claimed = evaluation ? jobs.updateClaimAssessment(id, lease.token)
                    : jobs.updateClaimAnalysis(id, lease.token);
            if (claimed == 0) {
                active.remove(key, lease);
                return;
            }
            lease.worker = Thread.ofVirtual().name("analysis-job-" + key).unstarted(() -> {
                try {
                    if (evaluation)
                        evaluate(owner, lease);
                    else
                        analyze(owner, lease);
                    completeJobIfReady(owner, lease);
                } catch (Exception failure) {
                    if (!stopping) {
                        tx.executeWithoutResult(s -> {
                            requireCurrentLeaseForUpdate(owner, lease, evaluation);
                            jobs.updateFailed(id);
                        });
                        log.error("analysis_job_failed jobId={} lane={}", id, evaluation ? "assessment" : "analysis",
                                failure);
                    }
                } finally {
                    jobs.updateRelease(id, lease.token);
                    active.remove(key, lease);
                    launchPendingAssessment(id, owner);
                }
            });
            lease.worker.start();
        } catch (RuntimeException failure) {
            active.remove(key, lease);
            throw failure;
        }
    }

    private void analyze(String owner, Lease lease) throws Exception {
        List<AnalysisJobItems> items = jobs.selectAllAnalysisItems(lease.jobId);
        // AI 분석은 최대 4개를 동시에 실행하고 결과를 DB에 저장한다. 프로필에는 등록 순서대로 반영한다.
        for (int base = 0; base < items.size(); base += 4) {
            List<Future<?>> futures = new ArrayList<>();
            int end = Math.min(base + 4, items.size());
            for (int i = base; i < end; i++) {
                AnalysisJobItems item = items.get(i);
                if (item.getResult() != null)
                    continue;
                futures.add(models.submit(() -> {
                    try {
                        AnalysisSegment segment = decodeSegment(item.getPayload());
                        Map<String, Object> result = analysis.analyzeSegment(segment);
                        tx.executeWithoutResult(s -> {
                            requireCurrentLeaseForUpdate(owner, lease, false);
                            jobs.updateAnalysisResult(item.getId(), JsonUtils.write(json, result));
                        });
                        item.setResult(JsonUtils.write(json, result));
                    } catch (RuntimeException failure) {
                        if (!stopping)
                            tx.executeWithoutResult(s -> {
                                requireCurrentLeaseForUpdate(owner, lease, false);
                                jobs.updateAnalysisStatus(item.getId(), "failed", "analysis_failed");
                            });
                        throw failure;
                    }
                }));
            }
            try {
                for (Future<?> future : futures)
                    future.get();
                for (int i = base; i < end; i++) {
                    AnalysisJobItems item = items.get(i);
                    try {
                        if (!applyAnalysisItem(owner, lease, item))
                            return;
                    } catch (RuntimeException failure) {
                        tx.executeWithoutResult(s -> {
                            requireCurrentLeaseForUpdate(owner, lease, false);
                            jobs.updateAnalysisStatus(item.getId(), "failed", "apply_failed");
                        });
                        throw failure;
                    }
                }
            } finally {
                for (Future<?> future : futures)
                    if (!future.isDone())
                        future.cancel(true);
            }
        }
    }

    private boolean applyAnalysisItem(String owner, Lease lease, AnalysisJobItems item) {
        boolean appliedResult = Boolean.TRUE.equals(tx.execute(s -> {
            Map<String, Object> job = requireCurrentLeaseForUpdate(owner, lease, false);
            if (!"running".equals(job.get("status")))
                throw ApiException.conflict("작업이 중단되었습니다.");
            AnalysisSegment segment = decodeSegment(item.getPayload());
            Map<String, Object> session = sessions.selectOwnerSession(owner, segment.getSessionId());
            boolean valid = session != null;
            List<Map<String, Object>> current = valid ? messages.selectAllSessionMessages(segment.getSessionId())
                    : List.of();
            if (segment.getEnd() > current.size())
                valid = false;
            if (valid) {
                for (int i = 0; i < segment.getTurns().size(); i++) {
                    Map<String, Object> before = segment.getTurns().get(i), now = current.get(segment.getStart() + i);
                    if (!before.get("id").toString().equals(now.get("id").toString())
                            || !before.get("user_text").equals(now.get("user_text")))
                        valid = false;
                }
            }
            boolean applied = valid
                    && analysis.applySegment(owner, segment, JsonUtils.parseMap(json, item.getResult()));
            jobs.updateAnalysisStatus(item.getId(), applied ? "completed" : "skipped",
                    applied ? null : "source_changed_or_already_applied");
            int remainder = integer(job, "remainder") + (applied ? segment.getTurns().size() : 0);
            Map<String, Object> payload = JsonUtils.parseMap(json, item.getPayload());
            // 기존 작업은 20쌍마다 평가한다. 새 작업부터 20~100쌍 단위의 평가 기준을 적용한다.
            boolean legacy = !payload.containsKey("assessmentBoundary");
            boolean boundary = legacy || Boolean.TRUE.equals(payload.get("assessmentBoundary"));
            if (applied && boundary && remainder >= MIN_ASSESSMENT_PAIRS) {
                Map<String, Object> counts = jobs.selectCounts(lease.jobId);
                jobs.insertAssessmentItem(lease.jobId, integer(counts, "assessment_created"),
                        JsonUtils.write(json, assessments.captureSnapshot(owner)));
                log.info("assessment_job_queued jobId={} pairs={} policy={}", lease.jobId,
                        legacy ? MIN_ASSESSMENT_PAIRS : remainder,
                        legacy ? "legacy_twenty_pairs" : "twenty_to_hundred_pairs");
                remainder = legacy ? remainder - MIN_ASSESSMENT_PAIRS : 0;
            }
            jobs.updateRemainder(lease.jobId, remainder);
            log.info("analysis_job_applied jobId={} ordinal={} outcome={} remainder={}", lease.jobId,
                    item.getOrdinal(), applied ? "completed" : "skipped", remainder);
            if (!applied) {
                // 원문이 바뀌면 분석 구간도 달라지므로 남은 작업은 건너뛴다.
                jobs.updateRemainingSkipped(lease.jobId);
                log.warn("analysis_job_replan_required jobId={} reason=source_changed_or_already_applied", lease.jobId);
            }
            return applied;
        }));
        afterCommit(() -> launchPendingAssessment(lease.jobId, owner));
        return appliedResult;
    }

    private void evaluate(String owner, Lease lease) {
        for (AnalysisJobItems item : jobs.selectAllAssessmentItems(lease.jobId)) {
            if ("failed".equals(item.getStatus()))
                return;
            Long itemId = item.getId();
            try {
                Map<String, Object> snapshot = JsonUtils.parseMap(json, item.getPayload());
                // AI 응답을 기다리는 동안에는 DB 잠금을 풀고, 저장 직전에 이 작업의 실행 권한을 다시 확인한다.
                if (jobs.selectAssessmentId(itemId) == null) {
                    assessments.evaluateAndSaveSnapshot(owner, snapshot, itemId,
                            () -> requireCurrentLeaseForUpdate(owner, lease, true));
                }
                tx.executeWithoutResult(s -> {
                    requireCurrentLeaseForUpdate(owner, lease, true);
                    jobs.updateAssessmentStatus(itemId, "completed", null);
                });
                log.info("assessment_job_completed jobId={} itemId={}", lease.jobId, itemId);
            } catch (RuntimeException failure) {
                tx.executeWithoutResult(s -> {
                    requireCurrentLeaseForUpdate(owner, lease, true);
                    jobs.updateAssessmentStatus(itemId, "failed", "assessment_failed");
                });
                throw failure;
            }
        }
    }

    // 저장할 때는 회원 행, 작업 행 순서로 잠근다. 실행 권한이 만료된 작업은 저장하지 못하게 한다.
    private Map<String, Object> requireCurrentLeaseForUpdate(String owner, Lease lease, boolean evaluation) {
        jobs.selectOwnerForUpdate(owner);
        Map<String, Object> job = jobs.selectJobForUpdate(lease.jobId);
        String lane = evaluation ? "assessment" : "analysis";
        if (job == null || !lease.token.equals(job.get(lane + "_token"))
                || !Boolean.TRUE.equals(job.get(lane + "_live"))) {
            throw ApiException.conflict("작업 임대가 변경되었습니다.");
        }
        return job;
    }

    private void completeJobIfReady(String owner, Lease lease) {
        tx.executeWithoutResult(s -> {
            jobs.selectOwnerForUpdate(owner);
            jobs.selectJobForUpdate(lease.jobId);
            if (jobs.updateCompleted(lease.jobId) == 1) {
                log.info("analysis_job_completed jobId={}", lease.jobId);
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
        return new AnalysisSegment(getLongValue(value, "sessionId"), integer(value, "start"), integer(value, "end"), turns,
                ids, JsonUtils.list(value.get("sources")));
    }

    private static Long getLongValue(Map<String, Object> value, String key) {
        return ((Number) value.get(key)).longValue();
    }

    private static int integer(Map<String, Object> value, String key) {
        return value.get(key) instanceof Number n ? n.intValue() : 0;
    }

    @PreDestroy
    public void close() {
        stopping = true;
        for (Lease lease : active.values())
            if (lease.worker != null)
                lease.worker.interrupt();
        models.shutdownNow();
    }
}
