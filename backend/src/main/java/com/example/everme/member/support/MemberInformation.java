package com.example.everme.member.support;

import com.example.everme.common.JsonUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 대변인에게 제공할 기본정보를 허용된 필드와 공개 등급으로 제한한다.
public final class MemberInformation {
    private MemberInformation() {}

    public static Map<String, Object> visible(Map<String, Object> information, int accessLevel) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> facts = JsonUtils.map(information.get("basicFacts"));
        Map<String, Object> visibleFacts = new LinkedHashMap<>();
        Map<String, Object> levels = JsonUtils.map(information.get("basicFactLevels"));
        for (String field : List.of("name", "birthDate", "birthYear", "nationality", "gender", "occupation",
                "formerOccupation", "currentWorkStatus")) {
            int defaultLevel = "name".equals(field) ? 1 : 2;
            int required = levels.containsKey(field) ? level(levels.get(field), 4) : defaultLevel;
            if (required <= accessLevel && facts.get(field) != null) visibleFacts.put(field, facts.get(field));
        }
        result.put("basicFacts", visibleFacts);
        if (level(information.get("overviewLevel"), 4) <= accessLevel && information.get("overview") instanceof String overview)
            result.put("overview", overview);
        List<Object> relationships = new ArrayList<>();
        for (Object value : JsonUtils.list(information.get("relationships"))) {
            Map<String, Object> relation = JsonUtils.map(value);
            if (level(relation.get("level"), 2) > accessLevel) continue;
            Map<String, Object> visibleRelation = new LinkedHashMap<>();
            for (String field : List.of("name", "relationToOwner", "aliases", "parentName", "birthYear")) {
                if (relation.get(field) != null) visibleRelation.put(field, relation.get(field));
            }
            if (!visibleRelation.isEmpty()) relationships.add(visibleRelation);
        }
        if (!relationships.isEmpty()) result.put("relationships", relationships);
        // 기억 원문은 기존 원문 검색 경로에서 현재 권한과 출처를 검증해 제공한다.
        return result;
    }

    private static int level(Object value, int fallback) {
        if (value == null) return fallback;
        String text = String.valueOf(value);
        if (text.matches("L?[1-4]")) return Integer.parseInt(text.replace("L", ""));
        return 4;
    }
}
