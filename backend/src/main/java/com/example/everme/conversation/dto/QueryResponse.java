package com.example.everme.conversation.dto;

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

  // 세션 필드를 펼쳐 기존 상세 조회 응답의 JSON 구조를 유지한다.
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Detail {
    private @JsonUnwrapped Session session;
    private Object analysis;
    private List<Turn> turns;
    // 첫 발언 전에 AI가 던진 추천 질문. 없으면 null이다.
    private String openingQuestion;

    public static Detail from(Map<String, Object> row) {
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> turns = (List<Map<String, Object>>) row.get("turns");
      return new Detail(Session.from(row), row.get("analysis"),
          turns.stream().map(Turn::from).toList(), (String) row.get("openingQuestion"));
    }
  }

  private static Long identifier(Map<String, Object> row, String key) {
    Number value = (Number) row.get(key);
    return value == null ? null : value.longValue();
  }
}
