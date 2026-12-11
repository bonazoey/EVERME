package com.example.everme.clone.service;

import com.example.everme.common.JsonUtils;
import com.example.everme.clone.dao.AnalysisJobDao;
import com.example.everme.clone.entity.AnalysisJobs;
import com.example.everme.clone.entity.AnalysisJobItems;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.support.AnalysisSegment;
import com.example.everme.clone.support.AnalysisJobEvents;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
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
    private final SessionsDao sessions;
    private final SessionMessagesDao messages;
    private final AnalysisService analysis;
    private final AssessmentService assessments;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final AnalysisJobEvents events;
    private final ExecutorService models = Executors.newFixedThreadPool(4, Thread.ofVirtual().factory());
    private final Map<String, Lease> active = new ConcurrentHashMap<>();
    private volatile boolean stopping;

    // 작업 ID, 실행 권한을 확인할 토큰, 작업을 수행하는 스레드를 함께 보관한다.
    private static final class Lease {
        private final Long jobId;
        private final UUID token = UUID.randomUUID();
        private Thread worker;

        // 실행할 작업 번호를 보관한다.
        private Lease(Long jobId) {
            this.jobId = jobId;
        }
    }

    public AnalysisJobService(AnalysisJobDao jobs, SessionsDao sessions, SessionMessagesDao messages, AnalysisService analysis,
            AssessmentService assessments, ObjectMapper json, TransactionTemplate tx, AnalysisJobEvents events) {
        this.jobs = jobs;
        this.sessions = sessions;
        this.messages = messages;
        this.analysis = analysis;
        this.assessments = assessments;
        this.json = json;
        this.tx = tx;
        this.events = events;
    }

    // 새 분석·평가를 시작하고, 끝나지 않은 작업이 있으면 이어서 처리한다.
    public Map<String, Object> registerJob(String email) {
        // 회원 확인부터 작업 등록까지 함께 처리한다. 중간에 실패하면 DB 변경을 취소한다.
        Long id = tx.execute(status -> {
            // 같은 회원의 요청이 동시에 작업을 등록하지 않도록 회원 행을 잠근다.
            if (jobs.selectOwnerForUpdate(email) == null) {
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
                    notifyAfterCommit(email, existingId);
                }
                return existingId;
            }
            return createJob(email);
        });
        // DB 저장이 커밋된 뒤 분석과 대기 중인 평가를 시작한다.
        afterCommit(() -> {
            launch(id, email, false);
            launchPendingAssessment(id, email);
        });
        // AI 처리가 끝날 때까지 기다리지 않고 작업 ID와 현재 진행 상태를 반환한다.
        return getJobStatus(email, id);
    }

    // 아직 분석하지 않은 대화를 모아 처리 순서와 평가 시점을 정하고 DB에 저장한다.
    private Long createJob(String email) {
        AnalysisJobs prevJob = jobs.selectLatestJob(email);
        // 첫 작업이면 기존 분석·평가 기록에서 계산하고, 이전 작업이 있으면 저장된 이월값을 쓴다.
        int remainder = prevJob == null ? assessments.countUnassessedPairs(email) : prevJob.getRemainder();
        boolean baseline = remainder >= MIN_ASSESSMENT_PAIRS; // 구버전에서 처리한 자료는 당시 프로필을 복원할 수 없어 현재 프로필로 한 번 평가한다.
        // 이전 분석을 현재 프로필로 평가할 때는 이월 쌍 수를 새 작업에서 다시 세지 않는다.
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
            boolean boundary = plannedPairs == MAX_ASSESSMENT_PAIRS
                    || (i == segments.size() - 1 && plannedPairs >= MIN_ASSESSMENT_PAIRS);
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
    }

    // 대화 100쌍마다 한 번씩, 마지막에 20쌍 이상 남으면 한 번 더 평가하도록 횟수를 센다.
    static int assessmentCount(int pairs) {
        return pairs / MAX_ASSESSMENT_PAIRS + (pairs % MAX_ASSESSMENT_PAIRS >= MIN_ASSESSMENT_PAIRS ? 1 : 0);
    }

    // AI에 보낼 대화를 최대 20쌍씩 나누고, 평가할 100쌍 경계에서는 끊어 준다.
    static List<AnalysisSegment> splitAnalysisSegments(List<AnalysisSegment> source, int remainder) {
        List<AnalysisSegment> result = new ArrayList<>();
        int count = remainder;
        for (AnalysisSegment original : source) {
            for (int offset = 0; offset < original.getTurns().size();) {
                int length = Math.min(Math.min(ANALYSIS_PAIRS, MAX_ASSESSMENT_PAIRS - count),
                        original.getTurns().size() - offset);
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
            }
        }
        return result;
    }

    // 사용자의 마지막 분석·평가 진행 상황을 가져오고, 작업이 없으면 빈 결과를 돌려준다.
    public Map<String, Object> getLatestJob(String owner) {
        AnalysisJobs job = jobs.selectLatestJob(owner);
        return job == null ? Map.of() : getJobStatus(owner, job.getId());
    }

    // 본인 작업인지 확인하고, 화면에서 현재 상태와 이후 진행 알림을 받을 수 있게 연결한다.
    public SseEmitter subscribe(String owner, Long id) {
        getJobStatus(owner, id);
        return events.subscribe(id, () -> getJobStatus(owner, id));
    }

    // DB 저장이 확정되면 연결된 화면에 진행 상황을 보내고, 전송에 실패해도 분석은 계속한다.
    private void notifyAfterCommit(String owner, Long id) {
        afterCommit(() -> {
            if (!events.hasSubscribers(id))
                return;
            try {
                events.publish(id, getJobStatus(owner, id));
            } catch (RuntimeException failure) {
                log.warn("analysis_job_notification_failed jobId={}", id, failure);
            }
        });
    }

    // 화면에 필요한 작업 상태와 분석·평가의 전체·완료·실패·건너뛴 개수를 가져온다.
    private Map<String, Object> getJobStatus(String owner, Long id) {
        return tx.execute(s -> {
            jobs.selectOwnerForUpdate(owner);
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
        });
    }

    // 분석 또는 평가 한쪽의 전체·완료·실패·건너뛴 개수를 묶는다.
    private Map<String, Object> buildLaneProgress(Map<String, Object> job, Map<String, Object> counts, String lane) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("total", integer(job, lane + "_total"));
        for (String state : List.of("completed", "failed", "skipped"))
            value.put(state, integer(counts, lane + "_" + state));
        return value;
    }

    // DB 저장이 확정된 뒤 다음 일을 실행하고, 저장이 취소되면 실행하지 않는다.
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

    // 기다리는 평가가 있고 이미 실행 중인 평가가 없으면 평가를 시작한다.
    private synchronized void launchPendingAssessment(Long id, String owner) {
        if (stopping || active.containsKey(id + ":assessment"))
            return;
        Map<String, Object> job = jobs.selectJob(id, owner);
        if (job != null && "running".equals(job.get("status"))
                && !jobs.selectAllAssessmentItems(id).isEmpty()) {
            launch(id, owner, true);
        }
    }

    // 10초마다 실행 권한을 연장해 오래 걸리는 작업도 계속 처리할 수 있게 한다.
    @Scheduled(fixedDelay = 10000)
    public void renewActiveLeases() {
        for (Lease lease : active.values())
            jobs.updateHeartbeat(lease.jobId, lease.token);
    }

    // 같은 작업이 중복 실행되지 않게 확인한 뒤 분석 또는 평가를 별도 스레드에서 실행한다.
    private void launch(Long id, String owner, boolean evaluation) {
        if (stopping)
            return;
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
            notifyAfterCommit(owner, id);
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
                            notifyAfterCommit(owner, id);
                        });
                        log.error("analysis_job_failed jobId={} lane={}", id, evaluation ? "assessment" : "analysis",
                                failure);
                    }
                } finally {
                    jobs.updateRelease(id, lease.token);
                    notifyAfterCommit(owner, id);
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

    // AI 분석을 최대 4개씩 동시에 요청하고, 받은 결과는 원래 순서대로 프로필에 반영한다.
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
                                notifyAfterCommit(owner, lease.jobId);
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
                            notifyAfterCommit(owner, lease.jobId);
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

    // 대화가 바뀌지 않았으면 분석 결과를 프로필에 반영하고, 평가할 때가 되면 평가를 등록한다.
    private boolean applyAnalysisItem(String owner, Lease lease, AnalysisJobItems item) {
        boolean appliedResult = Boolean.TRUE.equals(tx.execute(s -> {
            Map<String, Object> job = requireCurrentLeaseForUpdate(owner, lease, false);
            if (!"running".equals(job.get("status")))
                throw ApiException.conflict("작업이 중단되었습니다.");
            AnalysisSegment segment = decodeSegment(item.getPayload());
            boolean applied = isSegmentUnchanged(owner, segment)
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
            notifyAfterCommit(owner, lease.jobId);
            return applied;
        }));
        afterCommit(() -> launchPendingAssessment(lease.jobId, owner));
        return appliedResult;
    }

    // AI가 분석한 대화가 그동안 삭제되거나 내용·순서가 바뀌지 않았는지 확인한다.
    private boolean isSegmentUnchanged(String owner, AnalysisSegment segment) {
        if (sessions.selectOwnerSession(owner, segment.getSessionId()) == null)
            return false;
        List<Map<String, Object>> current = messages.selectAllSessionMessages(segment.getSessionId());
        if (segment.getEnd() > current.size())
            return false;
        for (int i = 0; i < segment.getTurns().size(); i++) {
            Map<String, Object> before = segment.getTurns().get(i);
            Map<String, Object> now = current.get(segment.getStart() + i);
            if (!before.get("id").toString().equals(now.get("id").toString())
                    || !before.get("user_text").equals(now.get("user_text")))
                return false;
        }
        return true;
    }

    // 등록된 평가를 순서대로 처리하고, 이미 결과가 저장된 평가는 AI에 다시 요청하지 않는다.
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
                    notifyAfterCommit(owner, lease.jobId);
                });
                log.info("assessment_job_completed jobId={} itemId={}", lease.jobId, itemId);
            } catch (RuntimeException failure) {
                tx.executeWithoutResult(s -> {
                    requireCurrentLeaseForUpdate(owner, lease, true);
                    jobs.updateAssessmentStatus(itemId, "failed", "assessment_failed");
                    notifyAfterCommit(owner, lease.jobId);
                });
                throw failure;
            }
        }
    }

    // 다른 실행자와 저장이 겹치지 않게 DB 행을 잠그고, 지금 실행자가 결과를 저장해도 되는지 확인한다.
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

    // 분석·평가에 남은 항목이 없으면 작업을 완료로 바꾸고 화면에 알린다.
    private void completeJobIfReady(String owner, Lease lease) {
        tx.executeWithoutResult(s -> {
            jobs.selectOwnerForUpdate(owner);
            jobs.selectJobForUpdate(lease.jobId);
            if (jobs.updateCompleted(lease.jobId) == 1) {
                notifyAfterCommit(owner, lease.jobId);
                log.info("analysis_job_completed jobId={}", lease.jobId);
            }
        });
    }

    // 나중에 다시 실행할 수 있도록 분석할 대화 묶음을 DB에 넣을 형태로 바꾼다.
    private Map<String, Object> encodeSegment(AnalysisSegment segment) {
        return Map.of("sessionId", segment.getSessionId(), "start", segment.getStart(), "end", segment.getEnd(),
                "turns", segment.getTurns(), "sources", segment.getSources());
    }

    // DB에 저장해 둔 입력을 읽어 AI 분석에 사용할 대화 묶음으로 되돌린다.
    private AnalysisSegment decodeSegment(Object payload) {
        Map<String, Object> value = JsonUtils.parseMap(json, payload);
        List<Map<String, Object>> turns = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object turn : JsonUtils.list(value.get("turns"))) {
            turns.add(JsonUtils.map(turn));
            ids.add(JsonUtils.text(JsonUtils.path(turn, "id")));
        }
        return new AnalysisSegment(getLongValue(value, "sessionId"), integer(value, "start"), integer(value, "end"),
                turns,
                ids, JsonUtils.list(value.get("sources")));
    }

    // 조회 결과에서 작업 번호 같은 필수 숫자를 Long으로 꺼낸다.
    private static Long getLongValue(Map<String, Object> value, String key) {
        return ((Number) value.get(key)).longValue();
    }

    // 조회 결과에서 개수를 정수로 꺼내고, 숫자가 없으면 0으로 본다.
    private static int integer(Map<String, Object> value, String key) {
        return value.get(key) instanceof Number n ? n.intValue() : 0;
    }

    // 서버가 종료될 때 실행 중인 작업에 중단을 요청하고 AI 분석 실행기도 닫는다.
    @PreDestroy
    public void close() {
        stopping = true;
        for (Lease lease : active.values())
            if (lease.worker != null)
                lease.worker.interrupt();
        models.shutdownNow();
    }
}
