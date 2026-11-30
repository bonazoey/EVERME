package com.example.everme.lab.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class LabQueryResponseTests {
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

  // 기존 Map 응답과 DTO 응답의 날짜·숫자·필드명 계약을 비교한다.
  @Test
  void userRetainsDatabaseFieldsAndTimestamp() throws Exception {
    Map<String, Object> row = Map.of("email", "member@example.test", "name", "민서", "profile_version", 2L,
        "created_at", Timestamp.from(Instant.parse("2026-11-29T01:00:00Z")));
    assertEquals(json.readTree(json.writeValueAsString(row)),
        json.readTree(json.writeValueAsString(LabQueryResponse.Member.from(row))));
  }

  // 세션 정보가 별도 중첩 없이 펼쳐지고 분석 NULL과 원문이 보존되는지 확인한다.
  @Test
  void detailRetainsFlatResponseAndNullAnalysis() throws Exception {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", 2L);
    row.put("member_email", "member@example.test");
    row.put("viewer_email", "member@example.test");
    row.put("conversation_type", "owner");
    row.put("topic", "일상");
    row.put("turn_count", 1);
    row.put("status", "generated");
    row.put("analysis", null);
    row.put("turns", List.of(Map.of("id", 3L, "session_id", 2L,
        "sequence_no", 1L, "ordinal", 1, "user_text", "안녕", "assistant_text", "반가워요")));
    String body = json.writeValueAsString(LabQueryResponse.Detail.from(row));
    assertEquals(json.readTree(json.writeValueAsString(row)), json.readTree(body));
    assertFalse(json.readTree(body).has("session"));
  }
}
