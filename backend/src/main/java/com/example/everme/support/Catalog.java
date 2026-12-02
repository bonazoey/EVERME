package com.example.everme.support;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.core.io.ClassPathResource;

import com.example.everme.common.JsonUtils;
import com.example.everme.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;

// AnalysisConfiguration이 load(json)로 카탈로그 빈을 등록한다.
public class Catalog {

  // 필드
  private final Map<String, Object> document;
  private final Map<String, Map<String, Object>> elements = new LinkedHashMap<>();
  private final Map<String, List<String>> domains = new LinkedHashMap<>();

  // 생성자
  // 7개 영역·140개 요소의 구조와 갱신 정책을 검증하고 요소 코드와 영역별 코드 목록의 색인을 만든다.
  public Catalog(Map<String, Object> source) {
    document = JsonUtils.copy(source);
    if (!"element-cap-v1".equals(JsonUtils.text(document.get("updatePolicyVersion")))) {
      throw new IllegalStateException("Invalid update policy version");
    }
    for (Object domainValue : JsonUtils.list(document.get("domains"))) {
      Map<String, Object> domain = JsonUtils.map(domainValue);
      ArrayList<String> codes = new ArrayList<String>();
      for (Object elementValue : JsonUtils.list(domain.get("elements"))) {
        Map<String, Object> element = JsonUtils.map(elementValue);
        String code = JsonUtils.text(element.get("code"));
        Map<String, Object> policy = JsonUtils.map(element.get("updatePolicy"));
        if (!code.equals(
                JsonUtils.text(domain.get("code")) + "." + JsonUtils.text(element.get("column")))
            || !JsonUtils.isIntegral(policy.get("maxWeight"))
            || !Set.of(10, 20, 40).contains(JsonUtils.integer(policy.get("maxWeight")))
            || JsonUtils.text(policy.get("rationale")).isBlank()) {
          throw new IllegalStateException("Invalid update policy: " + code);
        }
        if (elements.put(code, element) != null) {
          throw new IllegalStateException("Duplicate element");
        }
        codes.add(code);
      }
      if (codes.size() != 20) {
        throw new IllegalStateException("20 elements required per domain");
      }
      if (domains.put(JsonUtils.text(domain.get("code")), List.copyOf(codes)) != null) {
        throw new IllegalStateException("Duplicate domain");
      }
    }
    if (domains.size() != 7 || elements.size() != 140) {
      throw new IllegalStateException("Invalid catalog");
    }
  }

  // analysis/catalog.json을 읽어 검증된 일반 서비스용 카탈로그를 생성한다.
  @SuppressWarnings("unchecked")
  public static Catalog load(ObjectMapper json) throws IOException {
    try (InputStream in = new ClassPathResource("analysis/catalog.json").getInputStream()) {
      return new Catalog(json.readValue(in, Map.class));
    }
  }

  // 전체 카탈로그의 복사본을 반환해 호출부의 변경이 원본에 영향을 주지 않도록 한다.
  public Map<String, Object> document() {
    return JsonUtils.copy(document);
  }

  // 공통 점수 기준과 경계·반례 설명의 중복을 줄여 AI 분석 입력용 카탈로그를 구성한다.
  public Map<String, Object> analysisDocument() {
    Map<String, Object> result = JsonUtils.object();
    result.put("anchorRule", "각 요소의 anchorRef가 가리키는 anchorDefinitions의 점수 해석을 적용한다.");
    Map<String, Object> anchorDefinitions = JsonUtils.child(result, "anchorDefinitions");
    Map<Object, String> anchorRefs = new LinkedHashMap<>();
    result.put(
        "defaultBoundary",
        "요소 이름에 직접 해당하는 근거만 사용한다. 영역의 exclude를 이 점수로 대신 측정하지 않는다. 요소에 boundary 또는 counterExample이"
            + " 없으면 영역의 공통 규칙을 적용한다.");
    List<Object> list = JsonUtils.childList(result, "domains");
    for (Object domainValue : JsonUtils.list(document.get("domains"))) {
      Map<String, Object> domain = JsonUtils.map(domainValue);
      Map<String, Object> target = JsonUtils.object();
      list.add(target);
      for (String field : List.of("code", "label", "definition", "exclude")) {
        target.put(field, JsonUtils.copy(domain.get(field)));
      }
      List<Object> domainElements = JsonUtils.list(domain.get("elements"));
      Map<String, Object> first =
          JsonUtils.map(domainElements.isEmpty() ? null : domainElements.get(0));
      String commonCounter =
          JsonUtils.text(first.get("counterExample"))
              .replace(JsonUtils.text(first.get("label")), "{요소}");
      target.put("counterExample", commonCounter);
      List<Object> items = JsonUtils.childList(target, "elements");
      for (Object elementValue : domainElements) {
        Map<String, Object> element = JsonUtils.map(elementValue);
        Map<String, Object> item = JsonUtils.object();
        items.add(item);
        for (String field : List.of("code", "label", "positiveExample")) {
          item.put(field, JsonUtils.copy(element.get(field)));
        }
        Object anchors = element.get("anchors");
        String anchorRef = anchorRefs.get(anchors);
        if (anchorRef == null) {
          anchorRef = "scale_" + (anchorRefs.size() + 1);
          anchorRefs.put(anchors, anchorRef);
          anchorDefinitions.put(anchorRef, JsonUtils.copy(anchors));
        }
        item.put("anchorRef", anchorRef);
        String label = JsonUtils.text(element.get("label"));
        if (!JsonUtils.text(element.get("boundary")).startsWith(label + "에 직접 해당하는 근거만")) {
          item.put("boundary", JsonUtils.copy(element.get("boundary")));
        }
        if (!JsonUtils.text(element.get("counterExample"))
            .replace(label, "{요소}")
            .equals(commonCounter)) {
          item.put("counterExample", JsonUtils.copy(element.get("counterExample")));
        }
      }
    }
    return result;
  }

  // 영역 코드별 요소 코드 목록을 수정할 수 없는 맵으로 반환한다.
  public Map<String, List<String>> domains() {
    return Collections.unmodifiableMap(domains);
  }

  // 등록된 전체 요소 코드를 수정할 수 없는 집합으로 반환한다.
  public Set<String> codes() {
    return Collections.unmodifiableSet(elements.keySet());
  }

  // 요소 정의의 복사본을 반환하고 등록되지 않은 코드이면 잘못된 요청 예외를 발생시킨다.
  public Map<String, Object> element(String code) {
    if (!elements.containsKey(code)) {
      throw ApiException.bad("알 수 없는 분석 요소입니다.");
    }
    return JsonUtils.copy(elements.get(code));
  }

  // 요소 코드에 대응하는 DB 컬럼명을 반환한다.
  public String column(String code) {
    return JsonUtils.text(element(code).get("column"));
  }

  // 요소별 점수 갱신 정책에 정의된 최대 가중치를 반환한다.
  public int maxWeight(String code) {
    return JsonUtils.integer(JsonUtils.path(element(code), "updatePolicy", "maxWeight"));
  }

  // 카탈로그에 정의된 점수 갱신 정책의 버전을 반환한다.
  public String policyVersion() {
    return JsonUtils.text(document.get("updatePolicyVersion"));
  }

  // 등록된 분석 영역인지 검사하고 등록되지 않은 코드이면 잘못된 요청 예외를 발생시킨다.
  public void requireDomain(String code) {
    if (!domains.containsKey(code)) {
      throw ApiException.bad("알 수 없는 분석 영역입니다.");
    }
  }
}
