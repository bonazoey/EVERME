package com.example.everme.conversation.support;

import com.example.everme.common.TextValidation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;

// 대변인 답변의 문장별 사실·추론 표시와 불확실성을 서버 기준으로 검증·보정한다.
// 모델이 낸 claims로 answer·evidenceIds·inferred를 계산해 기존 단계 검증(AnswerEvidence)에 넘긴다.
public final class AnswerClaims {
    // 소유자 원문과 공개 범위로 제한된 저장 기본정보만 사실 근거로 인정한다.
  private static final Set<String> OWNER_FACT_TYPES = Set.of("SESSION_RAG", "MEMORY", "MEMBER_INFORMATION");
  private static final List<String> CLAIM_TYPES = List.of("FACT", "INFERENCE", "NOTE");
  private static final List<String> LEVELS = List.of("CERTAIN", "MODERATE", "UNCERTAIN");
  // 화면 표시 순서와 같다. INFERENCE_ONLY·PARTIAL_INFERENCE·CONFLICTING_RECORDS는 서버가 다시 계산한다.
  private static final List<String> REASONS =
      List.of(
          "INSUFFICIENT_EVIDENCE",
          "CONFLICTING_RECORDS",
          "INFERENCE_ONLY",
          "PARTIAL_INFERENCE",
          "OUTDATED_RECORD");

  // 음성으로 읽을 때 추론 문장 앞에 붙이는 표현. 화면의 '추론' 표시가 음성에서는 보이지 않아 말로 알린다.
  // 문장이 존댓말이면 "제 추측으로는", 반말이면 "내 생각엔"을 붙인다(클론 말투는 말투 카드에 따라 반말·존댓말이 정해진다).
  private static final String FORMAL_INFERENCE_PREFIX = "제 추측으로는";
  private static final String CASUAL_INFERENCE_PREFIX = "내 생각엔";
  // 존댓말 종결: "~요", "~니다", "~니까"(문장부호·공백 앞).
  private static final Pattern FORMAL_ENDING = Pattern.compile("(요|니다|니까)[.!?~…\\s]*$");
  // 소리 내어 읽지 않는 기호. 음성 전사를 원문과 비교할 때 불필요하게 막히지 않도록 뺀다.
  // 따옴표는 단어에 붙어 있으므로 그냥 지우고("수채화"를 → 수채화를), 괄호·마크다운 기호는 공백으로 바꾼다.
  private static final Pattern QUOTES = Pattern.compile("[\"“”‘’]");
  private static final Pattern UNSPOKEN = Pattern.compile("[\\[\\](){}「」『』<>*_`#]");

  private AnswerClaims() {}

  // 저장된 답변으로 음성에서 읽을 문장을 만든다.
  // 추론 문장 앞에는 그 문장 말투에 맞춰 "제 추측으로는"(존댓말)·"내 생각엔"(반말)을 붙이고,
  // 불확실성이 '확실'이 아니면 그 설명(없으면 답변 말투에 맞춘 기본 문장)을 마지막에 덧붙인다.
  // 문장 목록이 없는 예전 답변은 답변 전체를 읽는다.
  public static String speech(Map<String, Object> response) {
    List<String> sentences = new ArrayList<>();
    for (Object claim : JsonUtils.list(response.get("claims"))) {
      String text = readable(JsonUtils.text(JsonUtils.path(claim, "text")));
      if (text.isEmpty()) continue;
      if ("INFERENCE".equals(JsonUtils.text(JsonUtils.path(claim, "type")))
          && !text.startsWith(FORMAL_INFERENCE_PREFIX) && !text.startsWith(CASUAL_INFERENCE_PREFIX)) {
        text = (formal(text) ? FORMAL_INFERENCE_PREFIX : CASUAL_INFERENCE_PREFIX) + " " + text;
      }
      sentences.add(text);
    }
    boolean formalAnswer = !sentences.isEmpty() && formal(sentences.getLast());
    if (sentences.isEmpty()) {
      String answer = readable(JsonUtils.text(response.get("answer")));
      if (!answer.isEmpty()) sentences.add(answer);
    }
    Map<String, Object> uncertainty = JsonUtils.map(response.get("uncertainty"));
    String level = JsonUtils.text(uncertainty.get("level"));
    if (!sentences.isEmpty() && !level.isEmpty() && !"CERTAIN".equals(level)) {
      String note = readable(JsonUtils.text(uncertainty.get("note")));
      if (note.isEmpty()) {
        boolean uncertain = "UNCERTAIN".equals(level);
        note = formalAnswer
            ? (uncertain ? "확실하지 않은 내용이에요." : "일부는 확실하지 않아요.")
            : (uncertain ? "확실하지 않은 내용이야." : "일부는 확실하지 않아.");
      }
      sentences.add(note);
    }
    return String.join(" ", sentences);
  }

  // 문장이 존댓말 종결("~요", "~니다", "~니까")로 끝나는지 본다. 아니면 반말로 본다.
  static boolean formal(String text) {
    return FORMAL_ENDING.matcher(text).find();
  }

  // 읽지 않는 기호를 빼고 연속 공백을 하나로 줄인다.
  private static String readable(String text) {
    String unquoted = QUOTES.matcher(text).replaceAll("");
    return UNSPOKEN.matcher(unquoted).replaceAll(" ").replaceAll("\\s+", " ").trim();
  }

  // 문장 목록과 불확실성을 검증·보정하고, 단계 검증에 필요한 파생 필드를 채운 답변을 반환한다.
  public static Map<String, Object> normalize(Map<String, Object> output, AnswerEvidence evidence) {
    Map<String, Object> answer = JsonUtils.copy(output);
    List<Object> rawClaims = JsonUtils.list(answer.get("claims"));
    if (rawClaims.isEmpty() || rawClaims.size() > 12) {
      throw ApiException.badGateway("답변 문장은 1~12개여야 합니다.");
    }
    List<Object> claims = JsonUtils.array();
    LinkedHashSet<String> evidenceIds = new LinkedHashSet<>();
    List<String> texts = new ArrayList<>();
    boolean hasFact = false, hasInference = false;
    for (Object raw : rawClaims) {
      String text = JsonUtils.text(JsonUtils.path(raw, "text")).trim();
      TextValidation.modelText(text, 2000, "답변 문장");
      String type = JsonUtils.text(JsonUtils.path(raw, "type"));
      if (!CLAIM_TYPES.contains(type)) throw ApiException.badGateway("답변 문장 유형이 올바르지 않습니다.");
      List<Object> ids = JsonUtils.array();
      boolean citesOwnerFact = false;
      for (Object idValue : JsonUtils.list(JsonUtils.path(raw, "evidenceIds"))) {
        String id = JsonUtils.text(idValue);
        String sourceType = evidence.typeOf(id);
        if (sourceType == null) throw ApiException.badGateway("답변이 제공되지 않은 근거를 참조했습니다.");
        citesOwnerFact |= OWNER_FACT_TYPES.contains(sourceType);
        if (!ids.contains(id)) ids.add(id);
        evidenceIds.add(id);
      }
      // 소유자 기록을 인용하지 않은 '사실'은 확인된 사실로 보여주지 않고 추론으로 낮춘다.
      boolean relabeled = "FACT".equals(type) && !citesOwnerFact;
      if (relabeled) type = "INFERENCE";
      hasFact |= "FACT".equals(type);
      hasInference |= "INFERENCE".equals(type);
      Map<String, Object> claim = JsonUtils.object();
      claim.put("text", text);
      claim.put("type", type);
      claim.put("evidenceIds", ids);
      if (relabeled) claim.put("relabeled", true);
      claims.add(claim);
      texts.add(text);
    }
    answer.put("claims", claims);
    answer.put("answer", String.join(" ", texts));
    answer.put("evidenceIds", new ArrayList<Object>(evidenceIds));
    answer.put("candidates", candidates(JsonUtils.list(answer.get("candidates")), evidence));
    answer.put("inferred", hasInference);
    answer.put(
        "uncertainty",
        uncertainty(
            JsonUtils.map(answer.get("uncertainty")),
            JsonUtils.text(answer.get("stage")),
            hasFact,
            hasInference,
            evidence));
    return answer;
  }

  // 예측·가능성 질문의 판단 후보를 정리한다. 비율은 AI가 기록을 보고 매긴 추정치라 서버가 합이 100이 되게 맞추고 높은 순으로 정렬한다.
  // 제공하지 않은 근거 id는 지우고(후보는 보조 정보라 답변 전체를 실패시키지 않음), 비교할 후보가 2개 미만이면 보여주지 않는다.
  static List<Object> candidates(List<Object> raw, AnswerEvidence evidence) {
    List<Map<String, Object>> kept = new ArrayList<>();
    for (Object value : raw) {
      String text = JsonUtils.text(JsonUtils.path(value, "answer")).trim();
      String reasoning = JsonUtils.text(JsonUtils.path(value, "reasoning")).trim();
      if (text.isEmpty()) continue;
      TextValidation.modelText(text, 300, "판단 후보");
      if (!reasoning.isEmpty()) TextValidation.modelText(reasoning, 600, "판단 후보 이유");
      List<Object> ids = JsonUtils.array();
      for (Object idValue : JsonUtils.list(JsonUtils.path(value, "evidenceIds"))) {
        String id = JsonUtils.text(idValue);
        if (evidence.typeOf(id) != null && !ids.contains(id)) ids.add(id);
      }
      Map<String, Object> candidate = JsonUtils.object();
      candidate.put("answer", text);
      candidate.put("probability", Math.max(0, Math.min(100, (int) JsonUtils.longValue(JsonUtils.path(value, "probability")))));
      candidate.put("reasoning", reasoning);
      candidate.put("evidenceIds", ids);
      kept.add(candidate);
      if (kept.size() == 3) break;
    }
    if (kept.size() < 2) return JsonUtils.array();
    int sum = 0;
    for (Map<String, Object> candidate : kept) sum += (int) candidate.get("probability");
    int assigned = 0;
    for (Map<String, Object> candidate : kept) {
      int probability = sum == 0
          ? 100 / kept.size()
          : (int) Math.round((int) candidate.get("probability") * 100.0 / sum);
      candidate.put("probability", probability);
      assigned += probability;
    }
    kept.sort((a, b) -> Integer.compare((int) b.get("probability"), (int) a.get("probability")));
    // 반올림 차이는 가장 높은 후보에 더하거나 빼서 합을 정확히 100으로 맞춘다.
    Map<String, Object> top = kept.get(0);
    top.put("probability", (int) top.get("probability") + (100 - assigned));
    return new ArrayList<Object>(kept);
  }

  // 모델의 불확실성 판단을 받아들이되, 근거 상태로 확인되는 이유는 서버가 다시 계산해 단계를 낮추지 못하게 한다.
  private static Map<String, Object> uncertainty(
      Map<String, Object> raw, String stage, boolean hasFact, boolean hasInference, AnswerEvidence evidence) {
    String level = JsonUtils.text(raw.get("level"));
    if (!LEVELS.contains(level)) throw ApiException.badGateway("불확실성 단계가 올바르지 않습니다.");
    List<Object> conflicts = JsonUtils.array();
    for (Object rawConflict : JsonUtils.list(raw.get("conflicts"))) {
      List<Object> ids = JsonUtils.array();
      for (Object idValue : JsonUtils.list(JsonUtils.path(rawConflict, "evidenceIds"))) {
        String id = JsonUtils.text(idValue);
        if (evidence.typeOf(id) != null && !ids.contains(id)) ids.add(id);
      }
      String note = JsonUtils.text(JsonUtils.path(rawConflict, "note")).trim();
      // 서로 비교할 기록이 두 개 이상 확인된 충돌만 화면에 보여준다.
      if (ids.size() < 2 || note.isEmpty()) continue;
      TextValidation.modelText(note, 500, "기록 충돌 설명");
      Map<String, Object> conflict = JsonUtils.object();
      conflict.put("evidenceIds", ids);
      conflict.put("note", note);
      conflicts.add(conflict);
    }
    Set<String> reasons = new LinkedHashSet<>();
    for (Object value : JsonUtils.list(raw.get("reasons"))) {
      String reason = JsonUtils.text(value);
      if (REASONS.contains(reason)) reasons.add(reason);
    }
    reasons.removeAll(Set.of("CONFLICTING_RECORDS", "INFERENCE_ONLY", "PARTIAL_INFERENCE"));
    if (!conflicts.isEmpty()) reasons.add("CONFLICTING_RECORDS");
    if (hasInference) reasons.add(hasFact ? "PARTIAL_INFERENCE" : "INFERENCE_ONLY");
    if ("INSUFFICIENT".equals(stage)) {
      reasons.add("INSUFFICIENT_EVIDENCE");
      level = "UNCERTAIN";
    }
    // 추론·충돌·근거 부족 같은 이유가 하나라도 있으면 '확실'로 보여주지 않는다.
    if (!reasons.isEmpty() && "CERTAIN".equals(level)) level = "MODERATE";
    String note = JsonUtils.text(raw.get("note")).trim();
    if (!note.isEmpty()) TextValidation.modelText(note, 500, "불확실성 설명");
    Map<String, Object> result = JsonUtils.object();
    result.put("level", level);
    result.put("reasons", REASONS.stream().filter(reasons::contains).map(reason -> (Object) reason).toList());
    result.put("conflicts", conflicts);
    result.put("note", note);
    return result;
  }
}
