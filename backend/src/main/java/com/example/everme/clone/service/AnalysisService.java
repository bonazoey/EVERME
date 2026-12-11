package com.example.everme.clone.service;

import com.example.everme.conversation.service.ConversationKnowledgeService;
import com.example.everme.member.service.MemberDataService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;

import org.springframework.beans.BeanWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.SqlIdentifiers;
import com.example.everme.member.dao.MemberDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.clone.dao.ProfileDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.exception.ApiException;
import com.example.everme.clone.prompt.AnalysisPrompts;
import com.example.everme.clone.support.Catalog;
import com.example.everme.clone.support.AnalysisSegment;
import com.example.everme.clone.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 대화 구간 분석과 프로필 조회·초기화·점수 병합·저장을 담당한다.
@Service
public class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private final MemberDao memberDao;
    private final SessionsDao sessionDao;
    private final SessionMessagesDao messageDao;
    private final MemberDataService records;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Catalog catalog;
    private final AiSchemas schemas;
    private final Ai ai;
    private final Validation validation;
    private final ProfileDao profileDao;
    private final ConversationKnowledgeService memory;

    // 대화 조회, AI 분석, 프로필 저장에 필요한 객체를 전달받는다.
    public AnalysisService(MemberDao memberDao, SessionsDao sessionDao, SessionMessagesDao messageDao, MemberDataService records,
            ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, Validation validation,
            ProfileDao profileDao, ConversationKnowledgeService memory) {
        this.memberDao = memberDao;
        this.sessionDao = sessionDao;
        this.messageDao = messageDao;
        this.records = records;
        this.json = json;
        this.tx = tx;
        this.catalog = catalog;
        this.schemas = schemas;
        this.ai = ai;
        this.validation = validation;
        this.profileDao = profileDao;
        this.memory = memory;
    }

    // 같은 발언인지 비교할 수 있도록 앞뒤 공백과 연속된 공백을 정리한다.
    private static String normalizeSourceText(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }

    // 아직 분석하지 않은 대화를 대화방별로 최대 20쌍씩 묶고, 이미 반영한 같은 발언은 AI 입력에서 뺀다.
    public List<AnalysisSegment> preparePendingSegments(String user, List<Long> sessionIds) {
        records.requireMember(user);
        List<AnalysisSegment> segments = new ArrayList<>();
        Set<String> savedTexts = getPreviouslyAnalyzedTexts(user);
        for (Long sessionId : sessionIds) {
            Map<String, Object> row = records.requireOwnerSession(user, sessionId);
            int start = JsonUtils.integer(JsonUtils.parseMap(json, row.get("analysis")).get("ownerAnalyzedThrough"));
            List<Map<String, Object>> turns = messageDao.selectAllSessionMessages(sessionId);
            while (start < turns.size()) {
                int end = Math.min((start / 20 + 1) * 20, turns.size());
                List<Map<String, Object>> selected = new ArrayList<>(turns.subList(start, end));
                Set<String> seen = new HashSet<>(savedTexts);
                Set<String> ids = new HashSet<>();
                List<Object> sources = JsonUtils.array();
                for (Map<String, Object> turn : selected) {
                    String id = turn.get("id").toString();
                    String text = turn.get("user_text").toString();
                    ids.add(id);
                    if (seen.add(normalizeSourceText(text)))
                        sources.add(Map.of("id", id, "text", text));
                }
                segments.add(new AnalysisSegment(sessionId, start, end, selected, ids, sources));
                start = end;
            }
        }
        return segments;
    }

    // 대화 한 묶음을 AI에 보내 성향과 기억할 내용을 받고, 결과 형식과 근거 ID가 맞는지 확인한다.
    public Map<String, Object> analyzeSegment(AnalysisSegment segment) {
        if (segment.getSources().isEmpty())
            return Map.of("observations", List.of(), "memories", List.of());
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("sources", segment.getSources());
        input.put("summaries", List.of());
        input.put("catalog", catalog.buildAnalysisDocument());
        input.put("maxMemories", 40);
        input.put("maxReasonLength", 1000);
        Ai.Result response = ai.structured("analysis", AnalysisPrompts.ANALYSIS, input, schemas.analysis(catalog));
        // 검증이나 저장이 실패하더라도 이미 사용한 토큰은 확인할 수 있게 남긴다.
        log.info("analysis_model_usage sessionId={} start={} end={} model={} inputTokens={} outputTokens={} cachedTokens={} retries={} elapsedMs={}",
                segment.getSessionId(), segment.getStart(), segment.getEnd(), response.model(),
                response.inputTokens(), response.outputTokens(), response.cachedTokens(), response.retries(), response.elapsedMs());
        Map<String, Object> result = response.data();
        validation.analysis(result, extractSourceIds(segment.getSources()));
        return result;
    }

    // 이미 처리한 대화인지 확인한 뒤 새 분석을 프로필에 반영하고, 어디까지 처리했는지 함께 저장한다.
    public boolean applySegment(String user, AnalysisSegment segment, Map<String, Object> result) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            Map<String, Object> member = records.lockMember(user);
            Map<String, Object> current = JsonUtils.parseMap(json,
                    records.requireOwnerSession(user, segment.getSessionId()).get("analysis"));
            int through = JsonUtils.integer(current.get("ownerAnalyzedThrough"));
            if (through >= segment.getEnd())
                return false;
            if (through != segment.getStart())
                throw ApiException.conflict("분석 구간이 변경되었습니다. 다시 시도해 주세요.");
            ensureProfileRows(user);
            List<Object> observations = excludePreviouslyAnalyzedObservations(user, segment, result);
            updateProfile(user, mergeProfileObservations(getProfile(user), observations));
            completeAnalysisSegment(current, segment.getTurns(), segment.getSourceIds());
            current.put("ownerAnalyzedThrough", segment.getEnd());
            current.put("ownerContextAnalysis", result);
            long version = JsonUtils.longValue(member.get("profile_version"));
            if (sessionDao.updateSessionAnalysis(segment.getSessionId(), JsonUtils.write(json, current)) != 1
                    || memberDao.updateProfileVersion(user, version) != 1) {
                throw ApiException.conflict("대화 구간 분석 결과 저장 충돌입니다.");
            }
            memory.archiveOverflowOwnerMessages(user, user, "owner");
            return true;
        }));
    }

    // 이미 반영한 발언을 근거에서 빼고, 새 근거가 남은 분석만 돌려준다.
    private List<Object> excludePreviouslyAnalyzedObservations(String user, AnalysisSegment segment,
            Map<String, Object> result) {
        Set<String> saved = getPreviouslyAnalyzedTexts(user);
        Set<String> duplicateIds = new HashSet<>();
        for (Map<String, Object> turn : segment.getTurns()) {
            if (saved.contains(normalizeSourceText(turn.get("user_text").toString())))
                duplicateIds.add(turn.get("id").toString());
        }
        List<Object> observations = new ArrayList<>();
        for (Object item : JsonUtils.list(result.get("observations"))) {
            Map<String, Object> observation = JsonUtils.copy(JsonUtils.map(item));
            List<Object> ids = new ArrayList<>();
            for (Object id : JsonUtils.list(observation.get("sourceIds"))) {
                if (!duplicateIds.contains(id.toString()))
                    ids.add(id);
            }
            if (!ids.isEmpty()) {
                observation.put("sourceIds", ids);
                observations.add(observation);
            }
        }
        return observations;
    }

    // 같은 말을 점수에 또 반영하지 않도록 이전에 분석한 발언을 가져온다.
    private Set<String> getPreviouslyAnalyzedTexts(String user) {
        HashSet<String> set = new HashSet<String>();
        for (Map<String, Object> row : messageDao.selectAllSavedSources(user)) {
            set.add(normalizeSourceText(row.get("user_text").toString()));
        }
        return set;
    }

    // AI가 실제로 받은 대화만 근거로 쓰는지 확인할 수 있도록 대화 ID를 모은다.
    private static Set<String> extractSourceIds(List<Object> sources) {
        HashSet<String> set = new HashSet<String>();
        for (Object s : sources) {
            set.add(JsonUtils.text(JsonUtils.path(s, "id")));
        }
        return set;
    }

    // 처리한 대화의 ID와 발언을 기록하고, 해당 대화를 분석 완료 상태로 바꾼다.
    private void completeAnalysisSegment(
            Map<String, Object> details, List<Map<String, Object>> turns, Set<String> ids) {
        List<Object> evidence = JsonUtils.childList(details, "processedEvidence");
        List<Object> processed = JsonUtils.childList(details, "processedSourceIds");
        Set<String> known = new HashSet<>();
        processed.forEach(id -> known.add(JsonUtils.text(id)));
        for (Map<String, Object> turn : turns) {
            String id = turn.get("id").toString();
            if (ids.contains(id)) {
                if (known.add(id)) {
                    processed.add(id);
                    Map<String, Object> item = JsonUtils.object();
                    item.put("id", id);
                    item.put("user_text", turn.get("user_text").toString());
                    evidence.add(item);
                }
                messageDao.updateMessageStatus(Long.valueOf(id), "saved");
            }
        }
    }

    // 7개 성향 영역의 점수와 판단 근거를 가져오고, 아직 모르는 점수는 비워 둔다.
    public Map<String, Object> getProfile(String email) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Entry<String, List<String>> domain : catalog.getElementCodesByDomain().entrySet()) {
            Object profile = selectDomainProfile(domain.getKey(), email);

            BeanWrapper row = profile == null ? null : new BeanWrapperImpl(profile);
            Object metadata = row == null ? null : row.getPropertyValue("metadata");

            for (String code : domain.getValue()) {
                String property = JdbcUtils.convertUnderscoreNameToPropertyName(catalog.getColumnName(code));
                Map<String, Object> point = new LinkedHashMap<>();

                point.put("score", row == null ? null : (BigDecimal) row.getPropertyValue(property));

                Object meta = JsonUtils.path(metadata, code);
                point.put("weight", (int) JsonUtils.longValue(JsonUtils.path(meta, "weight"), 0));

                Object sources = JsonUtils.path(meta, "sourceIds");
                point.put("sourceIds", JsonUtils.isList(sources) ? sources : JsonUtils.array());
                point.put("reason", JsonUtils.text(JsonUtils.path(meta, "reason"), ""));

                result.put(code, point);
            }
        }
        return result;
    }

    // 평가 도중 기준이 섞이지 않도록 회원 정보를 잠그고, 현재 프로필과 버전을 함께 가져온다.
    public Map<String, Object> prepareProfileSnapshot(String email) {
        return tx.execute(
                s -> {
                    Map<String, Object> row = memberDao.selectMemberForUpdate(email);
                    if (row == null) {
                        throw new ApiException(404, "회원을 찾을 수 없습니다.");
                    }
                    ensureProfileRows(email);
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("memberEmail", email.toString());
                    r.put("name", row.get("name").toString());
                    r.put("version", ((Number) row.get("profile_version")).longValue());
                    r.put("elements", getProfile(email));
                    return r;
                });
    }

    // 세부 그래프에 표시할 20개 점수와, 각 점수에 마지막으로 반영한 판단 이유·실제 발언을 가져온다.
    public Map<String, Object> getDomainElements(String email, String domain) {
        catalog.validateDomainCode(domain); // 잘못된 영역 이름이 들어오면 조회 전에 거절한다.
        if (memberDao.selectMember(email) == null) {
            throw new ApiException(404, "회원을 찾을 수 없습니다.");
        }
        Object domainProfile = selectDomainProfile(domain, email);
        BeanWrapper row = domainProfile == null ? null : new BeanWrapperImpl(domainProfile);
        Object metadata = row == null ? null : row.getPropertyValue("metadata");
        Map<String, String> sources = getDomainEvidenceTexts(email, domain, metadata);
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String code : catalog.getElementCodesByDomain().get(domain)) {
            String property = JdbcUtils.convertUnderscoreNameToPropertyName(catalog.getColumnName(code));
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("code", code);
            element.put("label", catalog.getElementDefinition(code).get("label"));
            element.put("reason", JsonUtils.text(JsonUtils.path(metadata, code, "reason")));
            List<Map<String, Object>> evidence = new ArrayList<>();
            for (Object id : JsonUtils.list(JsonUtils.path(metadata, code, "sourceIds"))) {
                String text = sources.get(String.valueOf(id));
                if (text != null && !text.isBlank()) {
                    evidence.add(Map.of("messageId", id.toString(), "text", text));
                }
            }
            element.put("evidence", evidence);
            element.put("score", row == null ? null : (BigDecimal) row.getPropertyValue(property));
            elements.add(element);
        }
        return Map.of("domain", domain, "elements", elements);
    }

    // 영역 내 근거 ID를 모아 본인의 발언 원문을 한 번에 가져온다.
    private Map<String, String> getDomainEvidenceTexts(String email, String domain, Object metadata) {
        Set<Long> sourceIds = new HashSet<>();
        for (String code : catalog.getElementCodesByDomain().get(domain)) {
            for (Object id : JsonUtils.list(JsonUtils.path(metadata, code, "sourceIds"))) {
                try {
                    sourceIds.add(Long.valueOf(id.toString()));
                } catch (NumberFormatException ignored) {
                    // 이전 데이터의 잘못된 출처 ID는 원문 조회에서 제외한다.
                }
            }
        }
        Map<String, String> sources = new LinkedHashMap<>();
        if (!sourceIds.isEmpty()) {
            for (Map<String, Object> source : messageDao.selectAllAssessmentSources(email, new ArrayList<>(sourceIds))) {
                sources.put(source.get("id").toString(), JsonUtils.text(source.get("user_text")));
            }
        }
        return sources;
    }

    // 전체 성향 점수와 판단 근거를 7개 영역으로 나눠 DB에 저장한다.
    private void updateProfile(String email, Map<String, Object> elements) {
        for (Entry<String, List<String>> domain : catalog.getElementCodesByDomain().entrySet()) {
            Map<String, Object> scores = new LinkedHashMap<>();
            Map<String, Object> metadata = new LinkedHashMap<>();
            for (String code : domain.getValue()) {
                Object point = elements.get(code);
                Object score = JsonUtils.path(point, "score");
                scores.put(catalog.getColumnName(code), JsonUtils.isNumber(score) ? JsonUtils.decimal(score) : null);
                metadata.put(code, point);
            }
            SqlIdentifiers.profileColumns(scores.keySet());
            updateDomainProfile(domain.getKey(), email, scores, metadata);
        }
    }

    // 처음 분석하는 회원도 점수를 저장할 수 있도록 없는 영역별 프로필만 만들어 둔다.
    private void ensureProfileRows(String email) {
        for (String domain : catalog.getElementCodesByDomain().keySet()) {
            insertDomainProfile(domain, email);
        }
    }

    // 성향 영역에 맞는 테이블에 회원의 빈 프로필을 만들고, 이미 있으면 그대로 둔다.
    private void insertDomainProfile(String domain, String email) {
        switch (domain) {
            case "emotion" -> profileDao.insertProfileEmotionRow(email);
            case "values" -> profileDao.insertProfileValuesRow(email);
            case "interests" -> profileDao.insertProfileInterestsRow(email);
            case "decision" -> profileDao.insertProfileDecisionRow(email);
            case "habits" -> profileDao.insertProfileHabitsRow(email);
            case "relations" -> profileDao.insertProfileRelationsRow(email);
            case "expression" -> profileDao.insertProfileExpressionRow(email);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        }
    }

    // 성향 영역에 맞는 테이블의 점수와 판단 근거를 새 값으로 바꾼다.
    private void updateDomainProfile(String domain, String email, Map<String, Object> scores,
            Map<String, Object> metadata) {
        switch (domain) {
            case "emotion" -> profileDao.updateProfileEmotionRow(email, scores, metadata);
            case "values" -> profileDao.updateProfileValuesRow(email, scores, metadata);
            case "interests" -> profileDao.updateProfileInterestsRow(email, scores, metadata);
            case "decision" -> profileDao.updateProfileDecisionRow(email, scores, metadata);
            case "habits" -> profileDao.updateProfileHabitsRow(email, scores, metadata);
            case "relations" -> profileDao.updateProfileRelationsRow(email, scores, metadata);
            case "expression" -> profileDao.updateProfileExpressionRow(email, scores, metadata);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        }
    }

    // 정서·가치관 등 선택한 성향 영역에 맞는 테이블에서 회원의 프로필을 읽는다.
    private Object selectDomainProfile(String domain, String email) {
        return switch (domain) {
            case "emotion" -> profileDao.selectProfileEmotionRow(email);
            case "values" -> profileDao.selectProfileValuesRow(email);
            case "interests" -> profileDao.selectProfileInterestsRow(email);
            case "decision" -> profileDao.selectProfileDecisionRow(email);
            case "habits" -> profileDao.selectProfileHabitsRow(email);
            case "relations" -> profileDao.selectProfileRelationsRow(email);
            case "expression" -> profileDao.selectProfileExpressionRow(email);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        };
    }

    // 기존 점수와 새 분석을 근거의 무게에 따라 섞어 계산하고, 판단 이유와 출처는 새 분석으로 바꾼다.
    private Map<String, Object> mergeProfileObservations(Map<String, Object> currentElements,
            List<Object> observations) {
        Map<String, Object> next = JsonUtils.copy(currentElements);
        HashSet<String> seen = new HashSet<String>();
        for (Object observationValue : observations) {
            Map<String, Object> observation = JsonUtils.map(observationValue);
            String code = JsonUtils.text(observation.get("code"));
            int cap = catalog.getMaxWeight(code);
            if (!seen.add(code)) {
                throw ApiException.badGateway("Duplicate merge element");
            }
            Map<String, Object> previous = JsonUtils.map(currentElements.get(code));
            // 기존 점수가 명시적으로 null이면 "미관찰". score 키 자체가 없으면 기존처럼 검증 오류가 난다.
            boolean unobserved = previous.containsKey("score") && previous.get("score") == null;
            int weight = unobserved ? 0 : Math.min(JsonUtils.integer(previous.get("weight")), cap);
            int addition = JsonUtils.integer(observation.get("strength"));
            if (addition < 1 || addition > 3) {
                throw ApiException.badGateway("Invalid evidence strength");
            }
            int total = Math.addExact(weight, addition);
            BigDecimal observed = Validation.score(observation.get("score"));
            BigDecimal numerator = unobserved
                    ? observed.multiply(BigDecimal.valueOf(addition))
                    : Validation.score(previous.get("score"))
                            .multiply(BigDecimal.valueOf(weight))
                            .add(observed.multiply(BigDecimal.valueOf(addition)));
            Map<String, Object> point = JsonUtils.child(next, code);
            point.put("score", numerator.divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP));
            point.put("weight", Math.min(total, cap));
            point.put("sourceIds", JsonUtils.copy(observation.get("sourceIds")));
            point.put("reason", JsonUtils.text(observation.get("reason")));
        }
        return next;
    }
}
