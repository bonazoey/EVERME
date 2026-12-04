package com.example.everme.service;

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
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.SqlIdentifiers;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.exception.ApiException;
import com.example.everme.prompt.AnalysisPrompts;
import com.example.everme.support.Catalog;
import com.example.everme.support.AnalysisSegment;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

// 대화 구간 분석과 프로필 조회·초기화·점수 병합·저장을 담당한다.
@Service
public class AnalysisService {
    private final MemberDao memberDao;
    private final SessionDao sessionDao;
    private final MessageDao messageDao;
    private final MemberDataService records;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Catalog catalog;
    private final AiSchemas schemas;
    private final Ai ai;
    private final Validation validation;
    private final ProfileDao profileDao;
    private final ConversationKnowledgeService memory;

    public AnalysisService(MemberDao memberDao, SessionDao sessionDao, MessageDao messageDao, MemberDataService records,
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

    static String normalized(String text) {
        return text.strip().replaceAll("\\s+", " ");
    }

    // 완료된 20쌍 구간만 분석·반영한다. 체크포인트로 재요청 시 중복 반영을 막는다.
    public void analyzeCompletedContexts(String user, Long batch) {
        processContexts(user, batch, false);
    }

    // 수동 갱신은 20쌍 미만인 마지막 구간까지 반영하고 처리한 쌍 수를 반환한다.
    public int analyzePendingContexts(String user, Long batch) {
        return processContexts(user, batch, true);
    }

    private int processContexts(String user, Long batch, boolean includePartial) {
        records.requireMember(user);
        int processed = 0;
        while (true) {
            Map<String, Object> row = records.requireOwnerSession(user, batch);
            Map<String, Object> previous = JsonUtils.parseMap(json, row.get("analysis"));
            int through = JsonUtils.integer(previous.get("ownerAnalyzedThrough"));
            List<Map<String, Object>> turns = messageDao.selectAllSessionMessages(batch);
            int boundary = (through / 20 + 1) * 20;
            if (turns.size() <= through || (!includePartial && turns.size() < boundary))
                return processed;
            int end = Math.min(boundary, turns.size());
            List<Map<String, Object>> selected = new ArrayList<>(turns.subList(through, end));
            Set<String> seen = duplicateTexts(user);
            Set<String> ids = new HashSet<>();
            List<Object> sources = JsonUtils.array();
            for (Map<String, Object> turn : selected) {
                String id = turn.get("id").toString();
                ids.add(id);
                String text = turn.get("user_text").toString();
                if (seen.add(normalized(text)))
                    sources.add(Map.of("id", id, "text", text));
            }
            AnalysisSegment segment = new AnalysisSegment(batch, through, end, selected, ids, sources);
            applySegment(user, segment, analyzeSegment(segment));
            processed += end - through;
        }
    }

    // 시작 시점의 미분석 원문을 세션별 최대 20쌍 구간으로 고정한다.
    public List<AnalysisSegment> preparePendingSegments(String user, List<Long> sessionIds) {
        records.requireMember(user);
        List<AnalysisSegment> segments = new ArrayList<>();
        Set<String> savedTexts = duplicateTexts(user);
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
                    if (seen.add(normalized(text)))
                        sources.add(Map.of("id", id, "text", text));
                }
                segments.add(new AnalysisSegment(sessionId, start, end, selected, ids, sources));
                start = end;
            }
        }
        return segments;
    }

    // DB를 변경하지 않고 한 구간의 LLM 결과를 생성·검증한다.
    public Map<String, Object> analyzeSegment(AnalysisSegment segment) {
        if (segment.getSources().isEmpty())
            return Map.of("observations", List.of(), "memories", List.of());
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("sources", segment.getSources());
        input.put("summaries", List.of());
        input.put("catalog", catalog.buildAnalysisDocument());
        input.put("maxMemories", 40);
        input.put("maxReasonLength", 1000);
        Map<String, Object> result = ai
                .structured("analysis", AnalysisPrompts.ANALYSIS, input, schemas.analysis(catalog)).data();
        validation.analysis(result, sourceIds(segment.getSources()));
        return result;
    }

    // 최신 프로필을 잠근 상태에서 순서대로 병합해 병렬 분석의 버전 충돌과 중복 반영을 막는다.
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
            // 앞서 저장한 구간과 같은 문장은 관찰 근거에서 빼고, 남은 근거가 있는 관찰만 반영한다.
            Set<String> saved = duplicateTexts(user);
            Set<String> duplicateIds = new HashSet<>();
            for (Map<String, Object> turn : segment.getTurns()) {
                if (saved.contains(normalized(turn.get("user_text").toString())))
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
            updateProfile(user, mergeProfileObservations(getProfile(user), observations));
            complete(current, segment.getTurns(), segment.getSourceIds());
            current.put("ownerAnalyzedThrough", segment.getEnd());
            current.put("ownerContextAnalysis", result);
            long version = JsonUtils.longValue(member.get("profile_version"));
            if (sessionDao.updateSessionAnalysis(segment.getSessionId(), JsonUtils.write(json, current)) != 1
                    || memberDao.updateProfileVersion(user, version) != 1) {
                throw ApiException.conflict("대화 구간 분석 결과 저장 충돌입니다.");
            }
            memory.retain(user, user, "owner");
            return true;
        }));
    }

    Set<String> duplicateTexts(String user) {
        HashSet<String> set = new HashSet<String>();
        for (Map<String, Object> row : messageDao.selectAllSavedSources(user)) {
            set.add(normalized(row.get("user_text").toString()));
        }
        return set;
    }

    Set<String> sourceIds(List<Object> sources) {
        HashSet<String> set = new HashSet<String>();
        for (Object s : sources) {
            set.add(JsonUtils.text(JsonUtils.path(s, "id")));
        }
        return set;
    }

    // 영구 원문 ID를 반영 근거로 기록하고 처리 완료 상태를 갱신한다.
    private void complete(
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

    // 전체 프로필을 조회하고, 아직 수집하지 않은 요소의 점수는 null로 둔다.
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

    // 회원 행을 잠그고 초기 프로필 행을 준비한 뒤 버전과 전체 프로필을 가져온다.
    public Map<String, Object> getProfileSnapshot(String email) {
        return tx.execute(
                s -> {
                    Map<String, Object> row = memberDao.selectMemberForUpdate(email);
                    if (row == null) {
                        throw new ApiException(404, "테스트 사용자를 찾을 수 없습니다.");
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

    // 회원과 영역 코드를 확인한 뒤 해당 영역의 기존 프로필을 가져온다.
    private Object getDomainProfile(String email, String domain) {
        catalog.validateDomainCode(domain); // 예외 처리 부분인데 불필요한 거 같아서 나중에 다시 확인
        if (memberDao.selectMember(email) == null) {
            throw new ApiException(404, "회원을 찾을 수 없습니다.");
        }
        return selectDomainProfile(domain, email);
    }

    // 선택한 영역의 요소 코드, 이름, 점수를 묶고 미수집 점수는 null로 둔다.
    public Map<String, Object> getDomainElements(String email, String domain) {
        Object domainProfile = getDomainProfile(email, domain);
        BeanWrapper row = domainProfile == null ? null : new BeanWrapperImpl(domainProfile);
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String code : catalog.getElementCodesByDomain().get(domain)) {
            String property = JdbcUtils.convertUnderscoreNameToPropertyName(catalog.getColumnName(code));
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("code", code);
            element.put("label", catalog.getElementDefinition(code).get("label"));
            element.put("score", row == null ? null : (BigDecimal) row.getPropertyValue(property));
            elements.add(element);
        }
        return Map.of("domain", domain, "elements", elements);
    }

    // 전체 요소의 점수와 근거를 영역별로 나눠 저장한다.
    public void updateProfile(String email, Map<String, Object> elements) {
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

    // 영역별 초기 행을 준비한다. 이미 있는 행은 INSERT의 중복 처리로 유지한다.
    private void ensureProfileRows(String email) {
        for (String domain : catalog.getElementCodesByDomain().keySet()) {
            insertDomainProfile(domain, email);
        }
    }

    // 선택한 영역 테이블에 회원의 초기 프로필 행을 만든다.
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

    // 한 영역의 점수와 메타데이터를 해당 테이블에 반영한다.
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

    // 영역 코드에 맞는 테이블에서 회원의 프로필 행을 조회한다.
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

    // 새 관찰을 기존 점수에 가중 평균으로 반영하고 요소별 가중치 상한을 적용한다.
    public Map<String, Object> mergeProfileObservations(Map<String, Object> currentElements,
            List<Object> observations) {
        Map<String, Object> next = JsonUtils.copy(currentElements);
        HashSet<String> seen = new HashSet<String>();
        for (Object observationValue : observations) {
            Map<String, Object> observation = JsonUtils.map(observationValue);
            String code = JsonUtils.text(observation.get("code"));
            int cap = catalog.getMaxWeight(code);
            if (!seen.add(code)) {
                throw ApiException.invalid("Duplicate merge element");
            }
            Map<String, Object> previous = JsonUtils.map(currentElements.get(code));
            // 기존 점수가 명시적으로 null이면 "미관찰". score 키 자체가 없으면 기존처럼 검증 오류가 난다.
            boolean unobserved = previous.containsKey("score") && previous.get("score") == null;
            int weight = unobserved ? 0 : Math.min(JsonUtils.integer(previous.get("weight")), cap);
            int addition = JsonUtils.integer(observation.get("strength"));
            if (addition < 1 || addition > 3) {
                throw ApiException.invalid("Invalid evidence strength");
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
