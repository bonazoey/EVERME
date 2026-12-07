package com.example.everme.clone.service;

import com.example.everme.member.service.MemberDataService;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.AiUsage;
import com.example.everme.common.JsonUtils;
import com.example.everme.conversation.dao.MessageDao;
import com.example.everme.clone.dao.ProfileDao;
import com.example.everme.clone.entity.CloneAssessments;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.entity.CloneAssessmentDomains;
import com.example.everme.clone.prompt.AssessmentPrompts;
import com.example.everme.clone.support.Catalog;
import com.example.everme.clone.support.Validation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Comparator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 프로필의 정보 충분성을 평가하고 평가 결과·통계·추천 질문을 조회한다.
@Service
public class AssessmentService {
    private static final Logger log = LoggerFactory.getLogger(AssessmentService.class);
    private static final String POLICY = "dashboard-readiness-v2";
    private static final int MIN_NEW_PAIRS = 20;
    private static final List<String> CRITERIA = List.of("evidenceQuality", "contextualDiversity", "consistency");
    private static final Map<String, Integer> WEIGHTS = Map.of("coverage", 25, "evidenceQuality", 35,
            "contextualDiversity", 25, "consistency", 15);
    private static final List<String> LEVELS = List.of("유효한 근거 없음", "단편적 언급", "구체적 사례나 조건 일부", "여러 독립 사례와 상황·조건",
            "다양한 사례와 경계 조건·예외까지 확인");
    private final AnalysisService analysis;
    private final ProfileDao profileDao;
    private final MessageDao messageDao;
    private final MemberDataService records;
    private final TransactionTemplate tx;
    private final Ai ai;
    private final AiSchemas schemas;
    private final Catalog catalog;

    public AssessmentService(AnalysisService analysis, ProfileDao profileDao, MessageDao messageDao,
            MemberDataService records, TransactionTemplate tx, Ai ai, AiSchemas schemas, Catalog catalog) {
        this.analysis = analysis;
        this.profileDao = profileDao;
        this.messageDao = messageDao;
        this.records = records;
        this.tx = tx;
        this.ai = ai;
        this.schemas = schemas;
        this.catalog = catalog;
    }

    // 마지막 평가 이후 새로 반영된 대화가 20쌍 이상일 때 평가하고, 실패한 평가는 다음 요청에서 재시도한다.
    public void assessIfChanged(String email) {
        long started = System.nanoTime();
        try {
            assess(email);
        } catch (RuntimeException failure) {
            log.warn("dashboard_assessment_failed policy={} elapsedMs={} reason={}", POLICY,
                    (System.nanoTime() - started) / 1_000_000, failure.getMessage());
            throw failure;
        }
    }

    // 최신 평가에서 근거가 부족해 추가 확인이 필요한 질문만 대화에 전달한다.
    public List<String> getSuggestedQuestions(String email) {
        CloneAssessments assessment = profileDao.selectLatestCloneAssessment(email);
        if (assessment == null)
            return List.of();
        List<String> questions = new ArrayList<>();
        for (CloneAssessmentDomains domain : profileDao.selectAllCloneAssessmentDomains(assessment.getId())) {
            if (domain.getMissingInformation() == null)
                continue;
            for (Object item : domain.getMissingInformation()) {
                if (!(item instanceof Map<?, ?> entry) || !"suggestedQuestion".equals(entry.get("type"))
                        || !(entry.get("text") instanceof String text))
                    continue;
                String question = text.strip();
                if (!question.isEmpty() && !questions.contains(question))
                    questions.add(question);
            }
        }
        return questions;
    }

    private void assess(String email) {
        Map<String, Object> snapshot = analysis.prepareProfileSnapshot(email);
        long version = JsonUtils.longValue(snapshot.get("version"));
        CloneAssessments latest = profileDao.selectLatestCloneAssessment(email);
        if (version == 0 || isAssessmentForVersion(latest, version)) {
            log.info("dashboard_assessment_skipped reason={} profileVersion={}",
                    version == 0 ? "no_analyzed_profile" : "already_current", version);
            return;
        }
        Set<String> analyzedSourceIds = new HashSet<>();
        for (Map<String, Object> source : messageDao.selectAllSavedSources(email)) {
            String id = JsonUtils.text(source.get("id"));
            if (!id.isBlank())
                analyzedSourceIds.add(id);
        }
        int newPairs = countNewPairs(analyzedSourceIds, latest);
        if (newPairs < MIN_NEW_PAIRS) {
            log.info("dashboard_assessment_skipped reason=insufficient_new_pairs newPairs={} requiredPairs={}",
                    newPairs, MIN_NEW_PAIRS);
            return;
        }
        evaluateAndSaveSnapshot(email, captureSnapshot(email), null);
    }

    // 직전 등록 평가가 없을 때 기존 완료 평가를 기준으로 잔여 원문 수를 계산한다.
    public int countUnassessedPairs(String email) {
        Set<String> ids = new HashSet<>();
        // 한 세션의 원문들을 가져옴
        for (Map<String, Object> source : messageDao.selectAllSavedSources(email))
            ids.add(source.get("id").toString());
        return countNewPairs(ids, profileDao.selectLatestCloneAssessment(email));
    }

    // 프로필 반영 트랜잭션 안에서 평가 입력과 원문을 함께 고정한다.
    public Map<String, Object> captureSnapshot(String email) {
        Map<String, Object> snapshot = analysis.prepareProfileSnapshot(email);
        Set<String> analyzedSourceIds = new HashSet<>();
        for (Map<String, Object> source : messageDao.selectAllSavedSources(email))
            analyzedSourceIds.add(source.get("id").toString());
        Map<String, Object> elements = JsonUtils.map(snapshot.get("elements"));
        Set<Long> ids = new HashSet<>();
        for (Object value : elements.values()) {
            for (Object id : JsonUtils.list(JsonUtils.path(value, "sourceIds")))
                ids.add(Long.valueOf(id.toString()));
        }
        List<Map<String, Object>> sources = ids.isEmpty() ? new ArrayList<>()
                : new ArrayList<>(messageDao.selectAllAssessmentSources(email, new ArrayList<>(ids)));
        sources.sort(Comparator.comparingLong(row -> ((Number) row.get("id")).longValue()));
        Set<String> validIds = new HashSet<>();
        List<Object> sourceInput = new ArrayList<>();
        for (Map<String, Object> source : sources) {
            String id = source.get("id").toString();
            validIds.add(id);
            sourceInput.add(Map.of("id", id, "user_text", source.get("user_text")));
        }
        Map<String, List<String>> allowedEvidence = new LinkedHashMap<>();
        for (String code : catalog.getElementCodes()) {
            Set<String> linked = new HashSet<>();
            for (Object id : JsonUtils.list(JsonUtils.path(elements, code, "sourceIds")))
                linked.add(id.toString());
            List<String> allowed = new ArrayList<>();
            for (Map<String, Object> source : sources) {
                String id = source.get("id").toString();
                if (linked.contains(id))
                    allowed.add(id);
            }
            if (!allowed.isEmpty())
                allowedEvidence.put(code, allowed);
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("profile", snapshot);
        input.put("catalog", catalog.buildAnalysisDocument());
        input.put("sources", sourceInput);
        input.put("allowedEvidence", allowedEvidence);
        input.put("policy", Map.of("version", POLICY, "weights", WEIGHTS, "levels", LEVELS,
                "modelConfig", ai.models()));
        // 프롬프트는 시스템 지침으로만 전달하고, 감사용 스냅샷에는 별도로 보존한다.
        Map<String, Object> inputSnapshot = JsonUtils.copy(input);
        inputSnapshot.put("analyzedSourceIds", new ArrayList<>(analyzedSourceIds));
        JsonUtils.child(inputSnapshot, "policy").put("prompt", AssessmentPrompts.DASHBOARD_ASSESSMENT);
        inputSnapshot.put("schema", schemas.dashboardAssessment(catalog, allowedEvidence));
        return inputSnapshot;
    }

    // 큐 등록 당시의 입력을 사용하며 이후 프로필 변경과 무관하게 해당 버전을 저장한다.
    public void evaluateAndSaveSnapshot(String email, Map<String, Object> inputSnapshot, Long itemId) {
        evaluateAndSaveSnapshot(email, inputSnapshot, itemId, () -> {
        });
    }

    // 저장 트랜잭션에서 큐 실행자의 임대를 확인한 후 원자적으로 평가 결과를 확정한다.
    public void evaluateAndSaveSnapshot(String email, Map<String, Object> inputSnapshot, Long itemId,
            Runnable beforeSave) {
        Map<String, Object> snapshot = JsonUtils.map(inputSnapshot.get("profile"));
        long version = JsonUtils.longValue(snapshot.get("version"));
        Map<String, Object> elements = JsonUtils.map(snapshot.get("elements"));
        Set<String> validIds = new HashSet<>();
        for (Object source : JsonUtils.list(inputSnapshot.get("sources")))
            validIds.add(JsonUtils.text(JsonUtils.path(source, "id")));
        Map<String, Object> input = JsonUtils.copy(inputSnapshot);
        Object schema = input.remove("schema");
        input.remove("analyzedSourceIds");
        String prompt = JsonUtils.text(JsonUtils.child(input, "policy").remove("prompt"));
        log.info("dashboard_assessment_start itemId={} profileVersion={}", itemId, version);
        Ai.Result result = ai.structured("analysis", prompt, input, JsonUtils.map(schema),
                JsonUtils.map(JsonUtils.path(inputSnapshot, "policy", "modelConfig")));
        Validation.text(JsonUtils.text(JsonUtils.path(result.data(), "summaryProfile", "title")), 200, "요약 프로필 제목");
        Validation.text(JsonUtils.text(JsonUtils.path(result.data(), "summaryProfile", "description")), 4000, "요약 프로필");
        if (!JsonUtils.map(result.data().get("domains")).keySet().equals(catalog.getElementCodesByDomain().keySet())) {
            throw ApiException.badGateway("평가에는 7개 분류가 정확히 한 번씩 필요합니다.");
        }
        List<CloneAssessmentDomains> domains = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (String code : catalog.getElementCodesByDomain().keySet()) {
            Map<String, Object> verdict = JsonUtils.map(JsonUtils.path(result.data(), "domains", code));
            CloneAssessmentDomains domain = buildDomainAssessment(code, verdict, elements, validIds);
            domains.add(domain);
            total = total.add(domain.getScore() == null ? BigDecimal.ZERO : domain.getScore());
        }
        CloneAssessments assessment = new CloneAssessments();
        assessment.setMemberEmail(email);
        assessment.setAssessmentItemId(itemId);
        assessment.setSourceProfileVersion(version);
        assessment.setPolicyVersion(POLICY);
        assessment.setInputSnapshot(inputSnapshot);
        // 미평가 분류는 0점으로 포함하므로 분모는 항상 전체 7개 분류다.
        assessment.setOverallReadinessScore(total.divide(BigDecimal.valueOf(7), 2, RoundingMode.HALF_UP));
        Map<String, Object> metrics = new LinkedHashMap<>(AiUsage.metrics(result));
        metrics.put("summaryProfile", result.data().get("summaryProfile"));
        metrics.put("model", result.model());
        metrics.put("aggregation", "weighted_criteria_then_mean_of_seven_domains");
        metrics.put("weights", WEIGHTS);
        metrics.put("levels", LEVELS);
        metrics.put("policyVersion", POLICY);
        assessment.setMetrics(metrics);
        tx.executeWithoutResult(status -> {
            beforeSave.run();
            records.lockMember(email);
            if (itemId == null && isAssessmentForVersion(profileDao.selectLatestCloneAssessment(email), version))
                return;
            profileDao.insertCloneAssessment(assessment);
            for (CloneAssessmentDomains domain : domains) {
                domain.setAssessmentId(assessment.getId());
                profileDao.insertCloneAssessmentDomain(domain);
            }
        });
        log.info(
                "dashboard_assessment_completed policy={} profileVersion={} model={} elapsedMs={} inputTokens={} outputTokens={}",
                POLICY, version, result.model(), result.elapsedMs(), result.inputTokens(), result.outputTokens());
    }

    // 평가 스냅샷의 원문 ID와 비교해 여러 세션의 신규 반영 쌍을 합산한다.
    int countNewPairs(Set<String> analyzedSourceIds, CloneAssessments latest) {
        if (latest == null)
            return analyzedSourceIds.size();
        Map<String, Object> snapshot = latest.getInputSnapshot();
        if (snapshot != null && snapshot.containsKey("analyzedSourceIds")) {
            Set<String> previousIds = new HashSet<>();
            for (Object id : JsonUtils.list(snapshot.get("analyzedSourceIds")))
                previousIds.add(id.toString());
            int count = 0;
            for (String id : analyzedSourceIds)
                if (!previousIds.contains(id))
                    count++;
            return count;
        }
        // 이전 평가에는 전체 체크포인트가 없으므로 마지막 평가 근거 ID 이후의 원문만 신규로 취급한다.
        long lastId = 0;
        for (Object source : JsonUtils.list(JsonUtils.path(snapshot, "sources"))) {
            lastId = Math.max(lastId, JsonUtils.longValue(JsonUtils.path(source, "id")));
        }
        int count = 0;
        for (String id : analyzedSourceIds)
            if (Long.parseLong(id) > lastId)
                count++;
        return count;
    }

    private boolean isAssessmentForVersion(CloneAssessments assessment, long version) {
        return assessment != null && Long.valueOf(version).equals(assessment.getSourceProfileVersion())
                && POLICY.equals(assessment.getPolicyVersion());
    }

    // LLM 점수 범위·분류·원문 소유 범위를 검증하고 집계 점수는 서버에서 계산한다.
    private CloneAssessmentDomains buildDomainAssessment(String code, Map<String, Object> verdict,
            Map<String, Object> elements, Set<String> validIds) {
        BigDecimal total = BigDecimal.ZERO;
        Map<String, Object> criteria = new LinkedHashMap<>();
        for (String criterion : CRITERIA) {
            Map<String, Object> judgment = JsonUtils.map(verdict.get(criterion));
            Object value = judgment.get("level");
            if (!JsonUtils.isIntegral(value) || JsonUtils.integer(value) < 0 || JsonUtils.integer(value) > 4) {
                throw ApiException.badGateway("평가 단계는 0~4 정수여야 합니다.");
            }
            String explanation = JsonUtils.text(judgment.get("explanation"));
            Validation.text(explanation, 4000, "평가 기준 설명");
            int score = JsonUtils.integer(value) * 25;
            criteria.put(criterion, Map.of("level", JsonUtils.integer(value), "score", score,
                    "weight", WEIGHTS.get(criterion), "explanation", explanation));
            total = total.add(
                    BigDecimal.valueOf(score).multiply(BigDecimal.valueOf(WEIGHTS.get(criterion))).movePointLeft(2));
        }
        if (!JsonUtils.isList(verdict.get("evidence")))
            throw ApiException.badGateway("평가 근거 배열이 필요합니다.");
        List<Object> evidence = JsonUtils.list(verdict.get("evidence"));
        Set<String> covered = new HashSet<>();
        for (Object item : evidence) {
            String element = JsonUtils.text(JsonUtils.path(item, "code"));
            if (!catalog.getElementCodesByDomain().get(code).contains(element))
                throw ApiException.badGateway("평가 근거의 분류가 다릅니다.");
            if (!covered.add(element))
                throw ApiException.badGateway("평가 근거 요소가 중복되었습니다.");
            List<Object> known = JsonUtils.list(JsonUtils.path(elements, element, "sourceIds"));
            Set<String> knownIds = new HashSet<>();
            for (Object id : known)
                knownIds.add(id.toString());
            List<Object> cited = JsonUtils.list(JsonUtils.path(item, "sourceIds"));
            if (cited.isEmpty())
                throw ApiException.badGateway("평가 근거 원문이 없습니다.");
            Set<String> unique = new HashSet<>();
            for (Object id : cited) {
                if (!unique.add(id.toString()))
                    throw ApiException.badGateway("평가 근거 원문 ID가 중복되었습니다.");
                if (!validIds.contains(id.toString())) {
                    throw ApiException.badGateway(
                            "평가 원문이 조회된 소유자 범위에 없습니다. domain=" + code + " element=" + element + " sourceId=" + id);
                }
                if (!knownIds.contains(id.toString())) {
                    throw ApiException.badGateway("평가 원문이 해당 요소의 프로필 근거와 연결되지 않았습니다. domain=" + code + " element="
                            + element + " sourceId=" + id);
                }
            }
        }
        if (evidence.isEmpty() && total.signum() != 0)
            throw ApiException.badGateway("근거 없는 분류에 평가 점수를 부여할 수 없습니다.");
        BigDecimal coverage = BigDecimal.valueOf(covered.size() * 5L);
        criteria.put("coverage", Map.of("score", coverage, "weight", WEIGHTS.get("coverage"),
                "explanation", "검증된 근거 요소 " + covered.size() + "/20개"));
        total = total.add(coverage.multiply(BigDecimal.valueOf(25)).movePointLeft(2));
        String explanation = JsonUtils.text(verdict.get("explanation"));
        Validation.text(explanation, 4000, "분류 평가 설명");
        CloneAssessmentDomains domain = new CloneAssessmentDomains();
        domain.setDomain(code);
        domain.setScore(total.setScale(2, RoundingMode.HALF_UP));
        domain.setCoveredElementCount(covered.size());
        domain.setCriterionResults(criteria);
        domain.setEvidence(evidence);
        domain.setExplanation(explanation);
        List<Object> missing = new ArrayList<>();
        for (Object text : validateAndCollectTexts(verdict.get("missingInformation"), 20, "부족한 정보")) {
            missing.add(Map.of("type", "missingInformation", "text", text));
        }
        for (Object question : validateAndCollectTexts(verdict.get("suggestedQuestions"), 3, "추천 질문")) {
            missing.add(Map.of("type", "suggestedQuestion", "text", question));
        }
        domain.setMissingInformation(missing);
        return domain;
    }

    private List<Object> validateAndCollectTexts(Object value, int max, String label) {
        if (!JsonUtils.isList(value) || JsonUtils.list(value).size() > max)
            throw ApiException.badGateway(label + " 배열을 확인해 주세요.");
        for (Object item : JsonUtils.list(value)) {
            if (!(item instanceof String))
                throw ApiException.badGateway(label + " 문자열이 필요합니다.");
            Validation.text((String) item, 2000, label);
        }
        return JsonUtils.list(value);
    }

    // 회원의 최근 완료된 클론 평가를 조회한다.
    public CloneAssessments getLatestCloneAssessment(String email) {
        return profileDao.selectLatestCloneAssessment(email);
    }

    // 선택한 클론 평가의 영역별 결과를 조회한다.
    public List<CloneAssessmentDomains> getCloneAssessmentDomains(Long assessmentId) {
        return profileDao.selectAllCloneAssessmentDomains(assessmentId);
    }

    // 회원이 보낸 사용자 대화 메시지 수를 조회한다.
    public long getUserMessageCount(String email) {
        return messageDao.selectUserMessageCount(email);
    }

    // 회원의 완료된 클론 평가 수를 조회한다.
    public long getCompletedAssessmentCount(String email) {
        return profileDao.selectCompletedAssessmentCount(email);
    }

}
