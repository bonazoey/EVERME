package com.example.everme.lab.dto;

import java.util.List;
import java.util.Map;
import java.util.Date;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// DB 조회 응답의 필드를 명시하고 최종 JSON 직렬화는 Spring MVC에 맡긴다.
public final class LabQueryResponse {
  private LabQueryResponse() {}

  // 사용자 선택 목록에 필요한 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record User(
      Long id, String name,
      @JsonProperty("profile_version") Long profileVersion,
      @JsonProperty("created_at") Date createdAt) {
    public static User from(Map<String, Object> row) {
      return new User(identifier(row, "id"), (String) row.get("name"),
          identifier(row, "profile_version"), (Date) row.get("created_at"));
    }
  }

  // 분석 초안과 원문을 제외한 대화 목록 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Session(
      Long id,
      @JsonProperty("user_id") Long userId,
      @JsonProperty("viewer_id") Long viewerId,
      @JsonProperty("conversation_type") String conversationType,
      String topic,
      @JsonProperty("created_at") Date createdAt,
      @JsonProperty("turn_count") Integer turnCount,
      String status) {
    public static Session from(Map<String, Object> row) {
      Number count = (Number) row.get("turn_count");
      return new Session(identifier(row, "id"), identifier(row, "user_id"), identifier(row, "viewer_id"),
          (String) row.get("conversation_type"), (String) row.get("topic"),
          (Date) row.get("created_at"), count == null ? null : count.intValue(),
          (String) row.get("status"));
    }
  }

  // 원문 한 쌍이며 날짜 객체는 변환하지 않고 직렬화기에 전달한다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Turn(
      Long id,
      @JsonProperty("session_id") Long sessionId,
      @JsonProperty("sequence_no") Long sequenceNo,
      @JsonProperty("created_at") Date createdAt,
      String status, String metadata, Integer ordinal,
      @JsonProperty("user_text") String userText,
      @JsonProperty("assistant_text") String assistantText) {
    public static Turn from(Map<String, Object> row) {
      Number ordinal = (Number) row.get("ordinal");
      return new Turn(identifier(row, "id"), identifier(row, "session_id"), identifier(row, "sequence_no"),
          (Date) row.get("created_at"), (String) row.get("status"), (String) row.get("metadata"),
          ordinal == null ? null : ordinal.intValue(),
          (String) row.get("user_text"), (String) row.get("assistant_text"));
    }
  }

  // 내보내기에 사용하는 장기기억 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Memory(Long id, String content, String metadata) {
    public static Memory from(Map<String, Object> row) {
      return new Memory(identifier(row, "id"), (String) row.get("content"),
          (String) row.get("metadata"));
    }
  }

  // 분석 JSON은 가변 구조로 유지하고 목록·원문은 명시적인 DTO로 제공한다.
  public record Export(
      Object profile, Object catalog, List<Detail> batches,
      List<Memory> memories, Object run, Object evaluation) {}

  // 세션 필드를 펼쳐 기존 상세 조회 응답의 JSON 구조를 유지한다.
  public record Detail(
      @JsonUnwrapped Session session,
      Object analysis, List<Turn> turns) {
    public static Detail from(Map<String, Object> row) {
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> turns = (List<Map<String, Object>>) row.get("turns");
      return new Detail(Session.from(row), row.get("analysis"),
          turns.stream().map(Turn::from).toList());
    }
  }

  private static Long identifier(Map<String, Object> row, String key) {
    Number value = (Number) row.get(key);
    return value == null ? null : value.longValue();
  }
}
