package com.example.everme.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.Date;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

// DB 조회 응답의 필드를 명시하고 최종 JSON 직렬화는 Spring MVC에 맡긴다.
public final class QueryResponse {
  private QueryResponse() {
  }

  // 사용자 선택 목록에 필요한 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Member {
    private String email;
    private String name;
    private @JsonProperty("profile_version") Long profileVersion;
    private @JsonProperty("created_at") Date createdAt;

    public static Member from(Map<String, Object> row) {
      return new Member((String) row.get("email"), (String) row.get("name"),
          identifier(row, "profile_version"), (Date) row.get("created_at"));
    }
  }

  // 분석 초안과 원문을 제외한 대화 목록 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Session {
    private Long id;
    private @JsonProperty("member_email") String memberEmail;
    private @JsonProperty("viewer_email") String viewerEmail;
    private @JsonProperty("conversation_type") String conversationType;
    private String topic;
    private @JsonProperty("created_at") Date createdAt;
    private @JsonProperty("turn_count") Integer turnCount;
    private String status;

    public static Session from(Map<String, Object> row) {
      Number count = (Number) row.get("turn_count");
      return new Session(identifier(row, "id"), (String) row.get("member_email"), (String) row.get("viewer_email"),
          (String) row.get("conversation_type"), (String) row.get("topic"),
          (Date) row.get("created_at"), count == null ? null : count.intValue(),
          (String) row.get("status"));
    }
  }

  // 원문 한 쌍이며 날짜 객체는 변환하지 않고 직렬화기에 전달한다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Turn {
    private Long id;
    private @JsonProperty("session_id") Long sessionId;
    private @JsonProperty("sequence_no") Long sequenceNo;
    private @JsonProperty("created_at") Date createdAt;
    private String status;
    private String metadata;
    private Integer ordinal;
    private @JsonProperty("user_text") String userText;
    private @JsonProperty("assistant_text") String assistantText;
    private @JsonProperty("access_level") Integer accessLevel;

    public static Turn from(Map<String, Object> row) {
      Number ordinal = (Number) row.get("ordinal");
      return new Turn(identifier(row, "id"), identifier(row, "session_id"), identifier(row, "sequence_no"),
          (Date) row.get("created_at"), (String) row.get("status"), (String) row.get("metadata"),
          ordinal == null ? null : ordinal.intValue(),
          (String) row.get("user_text"), (String) row.get("assistant_text"),
          row.get("access_level") == null ? null : ((Number) row.get("access_level")).intValue());
    }
  }

  // 내보내기에 사용하는 장기기억 정보다.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Memory {
    private Long id;
    private String content;
    private String metadata;

    public static Memory from(Map<String, Object> row) {
      return new Memory(identifier(row, "id"), (String) row.get("content"),
          (String) row.get("metadata"));
    }
  }

  // 분석 JSON은 가변 구조로 유지하고 목록·원문은 명시적인 DTO로 제공한다.
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Export {
    private Object profile;
    private Object catalog;
    private List<Detail> batches;
    private List<Memory> memories;
    private Object run;
    private Object evaluation;

  }

  // 세션 필드를 펼쳐 기존 상세 조회 응답의 JSON 구조를 유지한다.
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Detail {
    private @JsonUnwrapped Session session;
    private Object analysis;
    private List<Turn> turns;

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
