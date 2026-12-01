package com.example.everme.service;

import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import static org.junit.jupiter.api.Assertions.*;
import com.example.everme.common.SqlIdentifiers;

import java.util.*;

import org.junit.jupiter.api.*;

import com.example.everme.ai.CloneTools;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;

import com.fasterxml.jackson.databind.*;

class ValidationTests {
  private final ObjectMapper json = new ObjectMapper();
  private Catalog catalog;
  private Validation validation;
  private ProfileService profiles;

  @BeforeEach
  void setup() throws Exception {
    catalog = Catalog.load(json);
    validation = new Validation(catalog);
    profiles = new ProfileService(null, null, json, catalog, null);
  }

  private Map<String, Object> readMap(String text) {
    return JsonUtils.readMap(json, text);
  }

  private List<Object> readList(String text) {
    return JsonUtils.list(JsonUtils.read(json, text));
  }

  private int length(Object value) {
    return JsonUtils.write(json, value).length();
  }

  private static Map<String, Object> observation(String code, int score, int strength) {
    Map<String, Object> item = JsonUtils.object();
    item.put("code", code);
    item.put("score", score);
    item.put("strength", strength);
    item.put("reason", "evidence");
    item.put("sourceIds", new ArrayList<Object>(List.of("a")));
    return item;
  }

  @Test
  void profileToolDescriptorLimitsCodeCountToOneThroughTwenty() throws Exception {
    CloneTools tools = new CloneTools(null, catalog, new AiSchemas(), null);
    Object codes =
        JsonUtils.path(
            readMap(tools.profile("member@example.test", 4).getToolDefinition().inputSchema()), "properties", "codes");
    assertEquals(1, JsonUtils.integer(JsonUtils.path(codes, "minItems")));
    assertEquals(20, JsonUtils.integer(JsonUtils.path(codes, "maxItems")));
    assertEquals(140, JsonUtils.list(JsonUtils.path(codes, "items", "enum")).size());
  }

  @Test
  void profileToolHidesHealthAndReligionElementsBelowL3() throws Exception {
    CloneTools tools = new CloneTools(null, catalog, new AiSchemas(), null);
    List<Object> visible =
        JsonUtils.list(
            JsonUtils.path(
                readMap(tools.profile("member@example.test", 2).getToolDefinition().inputSchema()),
                "properties", "codes", "items", "enum"));
    assertEquals(137, visible.size());
    assertFalse(visible.contains("values.health"));
    assertFalse(visible.contains("values.spirituality"));
    assertFalse(visible.contains("habits.health_checks"));
  }

  @Test
  void catalogHas140DistinctElementsAndExplicitAnchors() {
    assertEquals(140, catalog.codes().size());
    assertEquals(7, catalog.domains().size());
    for (String code : catalog.codes()) {
      Map<String, Object> e = catalog.element(code);
      assertEquals(5, JsonUtils.map(e.get("anchors")).size());
      assertFalse(JsonUtils.text(e.get("boundary")).isBlank());
    }
    assertTrue(
        JsonUtils.text(JsonUtils.path(catalog.element("relations.social_orientation"), "anchors", "0"))
            .contains("내향"));
    assertTrue(
        JsonUtils.text(
                JsonUtils.path(catalog.element("relations.social_orientation"), "anchors", "100"))
            .contains("외향"));
  }

  @Test
  void rejectsOutOfRangeAndNonNumericScores() {
    for (Object value : Arrays.asList(-1, 101, "50", 50.001, null))
      assertThrows(ApiException.class, () -> Validation.score(value));
    assertEquals(50, Validation.score(50).intValue());
  }

  @Test
  void compactCatalogPreservesEveryCodeAnchorAndExample() {
    Map<String, Object> compact = catalog.analysisDocument();
    Set<String> codes = new HashSet<String>();
    Map<String, Object> anchorDefinitions = JsonUtils.map(compact.get("anchorDefinitions"));
    for (Object domainValue : JsonUtils.list(compact.get("domains"))) {
      Map<String, Object> domain = JsonUtils.map(domainValue);
      assertFalse(JsonUtils.text(domain.get("exclude")).isBlank());
      assertFalse(JsonUtils.text(domain.get("counterExample")).isBlank());
      for (Object elementValue : JsonUtils.list(domain.get("elements"))) {
        Map<String, Object> element = JsonUtils.map(elementValue);
        String code = JsonUtils.text(element.get("code"));
        assertTrue(codes.add(code));
        assertFalse(element.containsKey("anchors"));
        assertEquals(
            catalog.element(code).get("anchors"),
            anchorDefinitions.get(JsonUtils.text(element.get("anchorRef"))));
        assertEquals(catalog.element(code).get("positiveExample"), element.get("positiveExample"));
        assertFalse(element.containsKey("updatePolicy"));
        assertFalse(element.containsKey("column"));
      }
    }
    Set<Object> uniqueAnchors = new HashSet<Object>();
    for (String code : catalog.codes()) uniqueAnchors.add(catalog.element(code).get("anchors"));
    assertEquals(uniqueAnchors.size(), anchorDefinitions.size());
    Map<String, Object> expanded = JsonUtils.copy(compact);
    expanded.remove("anchorRule");
    expanded.remove("anchorDefinitions");
    for (Object domain : JsonUtils.list(expanded.get("domains")))
      for (Object element : JsonUtils.list(JsonUtils.path(domain, "elements"))) {
        Map<String, Object> item = JsonUtils.map(element);
        item.put("anchors", anchorDefinitions.get(JsonUtils.text(item.get("anchorRef"))));
        item.remove("anchorRef");
      }
    assertTrue(length(compact) < length(expanded));
    System.out.printf(
        "Analysis catalog: before=%d after=%d anchorDefinitions=%d%n",
        length(expanded), length(compact), uniqueAnchors.size());
    assertEquals(catalog.codes(), codes);
    assertTrue(length(compact) < length(catalog.document()) / 2);
  }

  @Test
  void catalogRejectsMissingInvalidDuplicateAndUnknownPolicies() {
    for (int mode = 0; mode < 5; mode++) {
      Map<String, Object> doc = catalog.document();
      List<Object> elements =
          JsonUtils.list(JsonUtils.path(JsonUtils.list(doc.get("domains")).get(0), "elements"));
      Map<String, Object> first = JsonUtils.map(elements.get(0));
      switch (mode) {
        case 0 -> first.remove("updatePolicy");
        case 1 -> JsonUtils.child(first, "updatePolicy").put("maxWeight", 15);
        case 2 -> first.put("code", JsonUtils.text(JsonUtils.path(elements.get(1), "code")));
        case 3 -> elements.remove(0);
        case 4 -> doc.put("updatePolicyVersion", "unknown");
      }
      assertThrows(IllegalStateException.class, () -> new Catalog(doc));
    }
  }

  @Test
  void allElementsUseTheirOwnCapsAndRetainLowExistingWeights() {
    assertEquals("element-cap-v1", catalog.policyVersion());
    Map<Integer, Integer> counts = new HashMap<Integer, Integer>();
    for (String code : catalog.codes()) {
      int cap = catalog.maxWeight(code);
      counts.merge(cap, 1, Integer::sum);
      assertFalse(
          JsonUtils.text(JsonUtils.path(catalog.element(code), "updatePolicy", "rationale")).isBlank());
      Map<String, Object> old = JsonUtils.object();
      Map<String, Object> point = JsonUtils.child(old, code);
      point.put("score", 40);
      point.put("weight", 200);
      List<Object> observations = new ArrayList<Object>(List.of(observation(code, 60, 2)));
      String expected =
          switch (cap) {
            case 10 -> "43.33";
            case 20 -> "41.82";
            case 40 -> "40.95";
            default -> throw new AssertionError();
          };
      Map<String, Object> merged = JsonUtils.map(profiles.merge(old, observations).get(code));
      assertEquals(expected, JsonUtils.text(merged.get("score")));
      assertEquals(cap, JsonUtils.integer(merged.get("weight")));
    }
    assertEquals(Map.of(10, 38, 20, 48, 40, 54), counts);
    Map<String, Object> old = JsonUtils.object();
    Map<String, Object> family = JsonUtils.child(old, "values.family");
    family.put("score", 40);
    family.put("weight", 20);
    List<Object> observations = new ArrayList<Object>(List.of(observation("values.family", 60, 2)));
    assertEquals(
        22,
        JsonUtils.integer(
            JsonUtils.path(profiles.merge(old, observations), "values.family", "weight")));
  }

  @Test
  void analysisRejectsAssistantOrForgedSourcesAndDuplicateDimensions() throws Exception {
    Map<String, Object> analysis =
        readMap(
            """
{"observations":[{"code":"habits.exercise","score":80,"strength":2,"sourceIds":["assistant-id"],"reason":"운동한다"}],"memories":[]}
""");
    assertThrows(ApiException.class, () -> validation.analysis(analysis, Set.of("owner-id")));
    List<Object> observations = JsonUtils.list(analysis.get("observations"));
    JsonUtils.map(observations.get(0)).put("sourceIds", new ArrayList<Object>(List.of("owner-id")));
    validation.analysis(analysis, Set.of("owner-id"));
    observations.add(JsonUtils.copy(observations.get(0)));
    assertThrows(ApiException.class, () -> validation.analysis(analysis, Set.of("owner-id")));
  }

  @Test
  void mergeChecksLlmArithmeticAndPreservesUnknowns() throws Exception {
    Map<String, Object> old =
        readMap(
            """
{"habits.exercise":{"score":20,"weight":2},"values.family":{"score":null,"weight":0},"interests.music":{"score":50,"weight":2}}
""");
    List<Object> observations =
        readList(
            """
[{"code":"habits.exercise","score":80,"strength":1,"sourceIds":["a"],"reason":"actual practice"}]
""");
    Map<String, Object> merged = profiles.merge(old, observations);
    assertEquals(40, JsonUtils.integer(JsonUtils.path(merged, "habits.exercise", "score")));
    assertNull(JsonUtils.path(merged, "values.family", "score"));
    assertTrue(JsonUtils.map(merged.get("values.family")).containsKey("score"));
    assertEquals(50, JsonUtils.integer(JsonUtils.path(merged, "interests.music", "score")));
  }

  @Test
  void capsLegacyWeightAndRejectsUncappedOrSimpleAverageResults() throws Exception {
    Map<String, Object> old = readMap("{\"habits.plan_execution\":{\"score\":40,\"weight\":200}}");
    List<Object> observations =
        readList(
            "[{\"code\":\"habits.plan_execution\",\"score\":60,\"strength\":2,\"sourceIds\":[\"a\"],\"reason\":\"new"
                + " evidence\"}]");
    Map<String, Object> merged = profiles.merge(old, observations);
    assertEquals("41.82", JsonUtils.text(JsonUtils.path(merged, "habits.plan_execution", "score")));
    assertEquals(20, JsonUtils.integer(JsonUtils.path(merged, "habits.plan_execution", "weight")));
  }

  @Test
  void crossingCapUsesUncappedDenominatorAndNullHasNoPriorWeight() throws Exception {
    Map<String, Object> old = readMap("{\"habits.plan_execution\":{\"score\":40,\"weight\":19}}");
    List<Object> observations =
        readList(
            "[{\"code\":\"habits.plan_execution\",\"score\":60,\"strength\":3,\"sourceIds\":[\"a\"],\"reason\":\"new"
                + " evidence\"}]");
    assertEquals(
        "42.73",
        JsonUtils.text(
            JsonUtils.path(profiles.merge(old, observations), "habits.plan_execution", "score")));
    Map<String, Object> previous = JsonUtils.child(old, "habits.plan_execution");
    previous.put("score", null);
    previous.put("weight", 200);
    assertEquals(
        3,
        JsonUtils.integer(
            JsonUtils.path(profiles.merge(old, observations), "habits.plan_execution", "weight")));
  }

  @Test
  void refusesProfileIdentifierInjection() {
    assertThrows(
        IllegalArgumentException.class,
        () -> SqlIdentifiers.profileTable("emotion; DROP TABLE accounts"));
  }
}
