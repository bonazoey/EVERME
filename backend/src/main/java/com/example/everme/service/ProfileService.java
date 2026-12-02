package com.example.everme.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.common.JsonUtils;
import com.example.everme.common.SqlIdentifiers;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.exception.ApiException;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

// 분야별 DB 행과 모델에서 사용하는 요소별 프로필 구조를 연결한다.
// 분야별 프로필 조회·점수 누적 계산·갱신을 담당한다.
@Service
public class ProfileService {

    private final MemberDao memberDao;
    private final ProfileDao profileDao;
    private final MessageDao messageDao;
    private final Catalog catalog;
    private final TransactionTemplate tx;

    public ProfileService(MemberDao memberDao, ProfileDao profileDao, MessageDao messageDao, Catalog catalog, TransactionTemplate tx) {
        this.memberDao = memberDao;
        this.profileDao = profileDao;
        this.messageDao = messageDao;
        this.catalog = catalog;
        this.tx = tx;
    }

    // [V] 사용자 생성 시 초기 행을 만든다.
    public void initialize(String domain, String user) {
        insertProfile(domain, user);
    }

    // 영역별 프로필을 조회해 각 요소의 점수, 가중치, 근거를 하나로 묶는다.
    public Map<String, Object> profile(String email) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Entry<String, List<String>> domain : catalog.domains().entrySet()) {
            Object profile = selectProfile(domain.getKey(), email);

            if (profile == null) { // 일반 회원가입으로 만든 회원도 처음 분석을 사용할 때 분야별 행을 준비한다.
                insertProfile(domain.getKey(), email);
                profile = selectProfile(domain.getKey(), email);
            }

            BeanWrapper row = new BeanWrapperImpl(profile);
            Object metadata = row.getPropertyValue("metadata");

            for (String code : domain.getValue()) {
                String property = JdbcUtils.convertUnderscoreNameToPropertyName(catalog.column(code));
                Map<String, Object> point = new LinkedHashMap<>();

                point.put("score", (BigDecimal) row.getPropertyValue(property));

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

    // 사용자 버전과 분야별 프로필을 같은 잠금 범위에서 조회한다.
    public Map<String, Object> snapshot(String user) {
        return tx.execute(
                s -> {
                    Map<String, Object> row = memberDao.selectMemberForUpdate(user);
                    if (row == null) {
                        throw new ApiException(404, "테스트 사용자를 찾을 수 없습니다.");
                    }
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("memberEmail", user.toString());
                    r.put("name", row.get("name").toString());
                    r.put("version", ((Number) row.get("profile_version")).longValue());
                    r.put("elements", profile(user));
                    return r;
                });
    }

    // [V] 최근 완료된 클론 평가와 영역별 결과, 사용자 메시지 수와 완료된 평가 수를 조회한다.
    public Map<String, Object> getCloneAssessment(String email) {
        Map<String, Object> result = new LinkedHashMap<>();
        CloneAssessments assessment = profileDao.selectLatestCloneAssessment(email);
        result.put("assessment", assessment); // 종합 평가 카드
        result.put("elements", assessment == null ? List.of() : profileDao.selectAllCloneAssessmentDomains(assessment.getId())); // 수집 정보 현황 카드
        result.put("statistics", Map.of(
                "userMessageCount", messageDao.selectUserMessageCount(email), // 유저 메시지 카운트 (누적 대화 수 카드)
                "completedAssessmentCount", profileDao.selectCompletedAssessmentCount(email))); // 평가 완료 카운트 (누적 평가 수 카드)
        return result;
    }

    // 선택한 분야의 기존 DB 행만 조회한다. 미수집 분야 조회로 초기 행을 생성하지 않는다.
    public Object domainProfile(String email, String domain) {
        catalog.requireDomain(domain); // 예외 처리 부분인데 불필요한 거 같아서 나중에 다시 확인
        if (memberDao.selectMember(email) == null) {
            throw new ApiException(404, "회원을 찾을 수 없습니다.");
        }
        return selectProfile(domain, email);
    }

    // 선택한 영역의 요소 코드, 이름, 점수를 가져온다. 아직 수집하지 않은 점수는 null로 둔다.
    public Map<String, Object> domainTraits(String email, String domain) {
        Object trait = domainProfile(email, domain);
        BeanWrapper row = trait == null ? null : new BeanWrapperImpl(trait);
        List<Map<String, Object>> elements = new ArrayList<>();
        for (String code : catalog.domains().get(domain)) {
            String property = JdbcUtils.convertUnderscoreNameToPropertyName(catalog.column(code));
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("code", code);
            element.put("label", catalog.element(code).get("label"));
            element.put("score", row == null ? null : (BigDecimal) row.getPropertyValue(property));
            elements.add(element);
        }
        return Map.of("domain", domain, "elements", elements);
    }

    // 요소별 점수와 근거를 영역별 DB 행에 반영한다.
    public void updateProfile(String user, Map<String, Object> profile) {
        for (Entry<String, List<String>> domain : catalog.domains().entrySet()) {
            Map<String, Object> scores = new LinkedHashMap<>();
            Map<String, Object> metadata = new LinkedHashMap<>();
            for (String code : domain.getValue()) {
                Object point = profile.get(code);
                Object score = JsonUtils.path(point, "score");
                scores.put(catalog.column(code), JsonUtils.isNumber(score) ? JsonUtils.decimal(score) : null);
                metadata.put(code, point);
            }
            SqlIdentifiers.profileColumns(scores.keySet());
            updateProfile(domain.getKey(), user, scores, metadata);
        }
    }

    private void insertProfile(String domain, String memberEmail) {
        switch (domain) {
            case "emotion" -> profileDao.insertProfileEmotionRow(memberEmail);
            case "values" -> profileDao.insertProfileValuesRow(memberEmail);
            case "interests" -> profileDao.insertProfileInterestsRow(memberEmail);
            case "decision" -> profileDao.insertProfileDecisionRow(memberEmail);
            case "habits" -> profileDao.insertProfileHabitsRow(memberEmail);
            case "relations" -> profileDao.insertProfileRelationsRow(memberEmail);
            case "expression" -> profileDao.insertProfileExpressionRow(memberEmail);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        }
    }

    private void updateProfile(String domain, String memberEmail, Map<String, Object> scores,
            Map<String, Object> metadata) {
        switch (domain) {
            case "emotion" -> profileDao.updateProfileEmotionRow(memberEmail, scores, metadata);
            case "values" -> profileDao.updateProfileValuesRow(memberEmail, scores, metadata);
            case "interests" -> profileDao.updateProfileInterestsRow(memberEmail, scores, metadata);
            case "decision" -> profileDao.updateProfileDecisionRow(memberEmail, scores, metadata);
            case "habits" -> profileDao.updateProfileHabitsRow(memberEmail, scores, metadata);
            case "relations" -> profileDao.updateProfileRelationsRow(memberEmail, scores, metadata);
            case "expression" -> profileDao.updateProfileExpressionRow(memberEmail, scores, metadata);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        }
    }

    private Object selectProfile(String domain, String memberEmail) {
        return switch (domain) {
            case "emotion" -> profileDao.selectProfileEmotionRow(memberEmail);
            case "values" -> profileDao.selectProfileValuesRow(memberEmail);
            case "interests" -> profileDao.selectProfileInterestsRow(memberEmail);
            case "decision" -> profileDao.selectProfileDecisionRow(memberEmail);
            case "habits" -> profileDao.selectProfileHabitsRow(memberEmail);
            case "relations" -> profileDao.selectProfileRelationsRow(memberEmail);
            case "expression" -> profileDao.selectProfileExpressionRow(memberEmail);
            default -> throw new IllegalArgumentException("Unknown profile domain");
        };
    }

    // 요소별 상한을 적용한 가중 평균으로 다음 프로필 값을 계산한다.
    public Map<String, Object> merge(Map<String, Object> old, List<Object> observations) {
        Map<String, Object> next = JsonUtils.copy(old);
        HashSet<String> seen = new HashSet<String>();
        for (Object observationValue : observations) {
            Map<String, Object> observation = JsonUtils.map(observationValue);
            String code = JsonUtils.text(observation.get("code"));
            int cap = catalog.maxWeight(code);
            if (!seen.add(code)) {
                throw ApiException.invalid("Duplicate merge element");
            }
            Map<String, Object> previous = JsonUtils.map(old.get(code));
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
