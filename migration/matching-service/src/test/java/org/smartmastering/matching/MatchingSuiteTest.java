package org.smartmastering.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.MatchOptions;
import org.w3c.dom.Element;

/**
 * JUnit port of src/test/ml-modules/root/test/suites/matching. Each test method is one test module of the
 * suite, named after it; assertions and expected values are carried over unchanged.
 */
class MatchingSuiteTest extends SuiteSupport {
  // lib/lib.xqy
  static final String URI1 = "/source/1/doc1.xml";
  static final String URI2 = "/source/2/doc2.xml";
  static final String URI3 = "/source/3/doc3.xml";
  static final String URI4 = "/source/1/doc1.json";
  static final String URI5 = "/source/2/doc2.json";
  static final String URI6 = "/source/3/doc3.json";
  static final String URI7 = "/source/3/doc4.xml";
  static final String NAMESPACED_URI1 = "/source/1/namespaced-doc1.xml";
  static final String NAMESPACED_URI2 = "/source/2/namespaced-doc2.xml";
  static final String NAMESPACED_URI3 = "/source/3/namespaced-doc3.xml";
  static final String NAMESPACED_URI7 = "/source/3/namespaced-doc4.xml";
  static final String MATCH_OPTIONS_NAME = "match-test";
  static final String SCORE_OPTIONS_NAME = "score-options";
  static final String SCORE_OPTIONS_NAME2 = "score-options2";
  static final String NAMESPACED_MATCH_OPTIONS_NAME = "namespaced-match-test";

  /**
   * $lib:TEST-DATA. The XQuery map is built with map:new, where a later entry replaces an earlier one with the
   * same key: URI7 therefore ends up holding no-match.xml, exactly as put() does here.
   */
  static final Map<String, String> TEST_DATA = new LinkedHashMap<>();

  static {
    TEST_DATA.put(URI1, "doc1.xml");
    TEST_DATA.put(URI2, "doc2.xml");
    TEST_DATA.put(URI3, "doc3.xml");
    TEST_DATA.put(URI7, "doc4.xml");
    TEST_DATA.put(NAMESPACED_URI1, "namespaced-doc1.xml");
    TEST_DATA.put(NAMESPACED_URI2, "namespaced-doc2.xml");
    TEST_DATA.put(NAMESPACED_URI3, "namespaced-doc3.xml");
    TEST_DATA.put(NAMESPACED_URI7, "namespaced-doc4.xml");
    TEST_DATA.put(URI4, "doc1.json");
    TEST_DATA.put(URI5, "doc2.json");
    TEST_DATA.put(URI6, "doc3.json");
    TEST_DATA.put(URI7, "no-match.xml");
  }

  @Override
  String suite() {
    return "matching";
  }

  /** suite-setup.xqy */
  @BeforeAll
  void suiteSetup() {
    options.saveOptions(NAMESPACED_MATCH_OPTIONS_NAME, testFile("namespaced-match-options.xml"));
    options.saveOptions(MATCH_OPTIONS_NAME, testFile("match-options.xml"));
    options.saveOptions(SCORE_OPTIONS_NAME, testFile("scoring-options.xml"));
    options.saveOptions(SCORE_OPTIONS_NAME2, testFile("scoring-options2.xml"));
    TEST_DATA.forEach((uri, file) -> documents.insert(uri, testFile(file), List.of(Matcher.CONTENT_COLL)));
  }

  /** suite-teardown.xqy */
  @AfterAll
  void suiteTeardown() {
    options.deleteAll();
    TEST_DATA.keySet().forEach(documents::delete);
  }

  /** setup.xqy: seed the database with a block */
  @BeforeEach
  void setup() {
    blocks.blockMatch("/content1.xml", "/content2.xml");
  }

  /** teardown.xqy */
  @AfterEach
  void teardown() {
    blocks.deleteAll();
  }

  /** allow-match.xqy */
  @Test
  void allowMatch() {
    String uri1 = "/content1.xml";
    String uri2 = "/content2.xml";
    String uri3 = "/content3.xml";
    // setup.xqy creates a block. Remove it.
    boolean removed = blocks.allowMatch(uri2, uri1);
    // Attempt to remove a block that does not exist (should return false).
    boolean doesNotExist = blocks.allowMatch(uri1, uri3);
    // Blocks should be gone
    assertTrue(removed);
    assertFalse(doesNotExist);
    assertTrue(blocks.getBlocks(uri1).isEmpty());
    assertTrue(blocks.getBlocks(uri2).isEmpty());
  }

  /** block-match.xqy */
  @Test
  void blockMatch() {
    String uri3 = "/content3.xml";
    String uri4 = "/content4.xml";
    // No blocks in the beginning
    assertTrue(blocks.getBlocks(uri3).isEmpty());
    assertTrue(blocks.getBlocks(uri4).isEmpty());
    // Record a block
    blocks.blockMatch(uri3, uri4);
    // Now each doc should have a block on the other doc.
    assertEquals(List.of(uri4), blocks.getBlocks(uri3));
    assertEquals(List.of(uri3), blocks.getBlocks(uri4));
  }

  /** block-matches.xqy */
  @Test
  void blockMatches() {
    String uri1 = "/block-matches1.xml";
    String uri2 = "/block-matches2.xml";
    String uri3 = "/block-matches3.xml";
    String uri4 = "/block-matches4.xml";
    // No blocks in the beginning
    assertTrue(blocks.getBlocks(uri1).isEmpty());
    assertTrue(blocks.getBlocks(uri2).isEmpty());
    assertTrue(blocks.getBlocks(uri3).isEmpty());
    assertTrue(blocks.getBlocks(uri4).isEmpty());
    // Record a block
    blocks.blockMatches(List.of(uri1, uri2, uri3, uri4));
    // Now each doc should have a block on the other doc.
    assertSameValues(List.of(uri2, uri3, uri4), blocks.getBlocks(uri1));
    assertSameValues(List.of(uri1, uri3, uri4), blocks.getBlocks(uri2));
    assertSameValues(List.of(uri1, uri2, uri4), blocks.getBlocks(uri3));
    assertSameValues(List.of(uri1, uri2, uri3), blocks.getBlocks(uri4));
  }

  /** filter-for-required-queries.xqy */
  @Test
  void filterForRequiredQueries() {
    TestQuery given = new TestQuery("given", "LINDSEY", 12);
    TestQuery family = new TestQuery("family", "JONES", 8);
    TestQuery number = new TestQuery("number", "45", 5);
    TestQuery postal = new TestQuery("postal", "18505", 3);
    TestQuery state = new TestQuery("state", "PA", 1);
    List<TestQuery> remainingQueries = List.of(given, family, number, postal, state);
    double threshold = 15;
    List<List<TestQuery>> actual = Matcher.filterForRequiredQueries(remainingQueries, 0, threshold, List.of());
    // We should get back four groups of queries
    assertEquals(4, actual.size());
    // Weights for $given + $family = 20
    assertEquals(List.of(given, family), actual.get(0));
    // Weights for $given + $number = 17
    assertEquals(List.of(given, number), actual.get(1));
    // Weights for $given + $postal = 15
    assertEquals(List.of(given, postal), actual.get(2));
    // Weights for $family + $number + $postal = 16
    assertEquals(List.of(family, number, postal), actual.get(3));
  }

  /** find-document-matches-by-options-name.xqy */
  @Test
  void findDocumentMatchesByOptionsName() {
    long telemetryCount = telemetry.getUsageCount();
    ContentDocument doc = doc(URI2);
    MatchResults actual = matcher.findDocumentMatchesByOptionsName(doc, MATCH_OPTIONS_NAME);

    List<MatchResults.Result> defMatch = withThreshold(actual, "Definitive Match");
    assertSameValues(List.of(URI3), uris(defMatch));
    assertEquals(1, defMatch.size());
    assertEquals(1, defMatch.stream().filter(r -> r.action().equals(MERGE_ACTION)).count());
    assertTrue(defMatch.stream().allMatch(r -> r.matches() == null));
    assertEquals(telemetryCount + 1, telemetry.getUsageCount());

    List<MatchResults.Result> likelyMatch = withThreshold(actual, "Likely Match");
    assertSameValues(List.of(URI1), uris(likelyMatch));
    assertEquals(1, likelyMatch.size());
    assertEquals(1, likelyMatch.stream().filter(r -> r.action().equals(NOTIFY_ACTION)).count());
    assertTrue(likelyMatch.stream().allMatch(r -> r.matches() == null));
  }

  /** get-blocks-no-uri.xqy */
  @Test
  void getBlocksNoUri() {
    assertEquals(List.of(), blocks.getBlocks(null));
  }

  /** include-matches.xqy */
  @Test
  void includeMatches() {
    ContentDocument doc = doc(URI2);
    MatchResults actual = matcher.findDocumentMatchesByOptionsName(doc, MATCH_OPTIONS_NAME, true);

    List<MatchResults.Result> defMatch = withThreshold(actual, "Definitive Match");
    assertSameValues(List.of(URI3), uris(defMatch));
    assertEquals(1, defMatch.size());
    assertEquals(1, defMatch.stream().filter(r -> r.action().equals(MERGE_ACTION)).count());
    assertNotNull(defMatch.get(0).matches());
    assertEquals(6, defMatch.get(0).matches().size());

    List<MatchResults.Result> likelyMatch = withThreshold(actual, "Likely Match");
    assertSameValues(List.of(URI1), uris(likelyMatch));
    assertEquals(1, likelyMatch.size());
    assertEquals(1, likelyMatch.stream().filter(r -> r.action().equals(NOTIFY_ACTION)).count());
    assertNotNull(likelyMatch.get(0).matches());
    assertEquals(3, likelyMatch.get(0).matches().size());
  }

  /** match-option-names-as-json.xqy */
  @Test
  void matchOptionNamesAsJson() {
    assertSameValues(
        List.of(MATCH_OPTIONS_NAME, SCORE_OPTIONS_NAME, SCORE_OPTIONS_NAME2, NAMESPACED_MATCH_OPTIONS_NAME),
        options.getOptionNames());
  }

  /** match-response.xqy */
  @Test
  void matchResponse() {
    assertMatchResponse(URI2, MATCH_OPTIONS_NAME);
  }

  /** namespaced-match-response.xqy */
  @Test
  void namespacedMatchResponse() {
    assertMatchResponse(NAMESPACED_URI2, NAMESPACED_MATCH_OPTIONS_NAME);
  }

  /** The body shared by match-response.xqy and namespaced-match-response.xqy. */
  private void assertMatchResponse(String uri, String optionsName) {
    ContentDocument doc = doc(uri);
    MatchOptions opts = MatchOptions.ofXml(options.getOptionsAsXml(optionsName).orElseThrow());

    // test page length gt # of results
    MatchResults actual = matcher.findDocumentMatchesByOptions(doc, opts, 1, 6, true);
    assertEquals(6, actual.pageLength());
    assertEquals(2, actual.results().size());
    assertEquals(1, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 0);

    // test page length < # of results
    actual = matcher.findDocumentMatchesByOptions(doc, opts, 1, 1, true);
    assertEquals(1, actual.pageLength());
    assertEquals(1, actual.results().size());
    assertEquals(1, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 0);

    // test last page
    actual = matcher.findDocumentMatchesByOptions(doc, opts, 2, 2, true);
    assertEquals(2, actual.pageLength());
    assertEquals(1, actual.results().size());
    assertEquals(2, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 1);

    // test no results
    doc = doc(URI7);
    actual = matcher.findDocumentMatchesByOptions(doc, opts, 5, 2, true);
    assertEquals(2, actual.pageLength());
    assertEquals(0, actual.results().size());
    assertEquals(5, actual.start());
    assertEquals(0, actual.total());
  }

  /** for $r at $i in $actual/result order by $r/@index return test:assert-equal($i + $offset, $r/@index) */
  private static void assertIndexes(MatchResults actual, int offset) {
    List<Integer> indexes = actual.results().stream().map(MatchResults.Result::index).sorted().toList();
    for (int i = 1; i <= indexes.size(); i++) {
      assertEquals(i + offset, indexes.get(i - 1));
    }
  }

  /** match-with-posted-options.sjs */
  @Test
  void matchWithPostedOptions() throws Exception {
    JsonNode opts = options.getOptionsAsJson(MATCH_OPTIONS_NAME).orElseThrow();
    HttpResponse<String> response = postSmMatch(
        "rs:uri=" + urlEncode(URI1) + "&rs:pageLength=6&rs:includeMatches=true", JSON.writeValueAsString(opts));
    JsonNode actual = JSON.readTree(response.body());
    assertEquals(200, response.statusCode());
    assertEquals("2", actual.at("/results/total").asText());
    assertEquals("6", actual.at("/results/page-length").asText());
    assertEquals("1", actual.at("/results/start").asText());
    assertEquals(2, actual.at("/results/result").size());
    // Test includesMatches option
    for (JsonNode result : actual.at("/results/result")) {
      assertTrue(result.at("/matches/match").size() > 0);
    }

    response = postSmMatch(
        "rs:uri=" + urlEncode(URI1) + "&rs:pageLength=6&rs:includeMatches=false", JSON.writeValueAsString(opts));
    actual = JSON.readTree(response.body());
    for (JsonNode result : actual.at("/results/result")) {
      assertFalse(result.has("matches") && result.at("/matches/match").size() > 0);
    }
  }

  /** options-to-json.sjs */
  @Test
  void optionsToJson() {
    JsonNode actual = options.getOptionsAsJson(MATCH_OPTIONS_NAME).orElseThrow();
    assertEquals("200", actual.at("/options/tuning/maxScan").asText());
    assertEquals(7, actual.at("/options/propertyDefs/properties").size());
    assertEquals(2, actual.at("/options/algorithms").size());
  }

  /** results-to-json.sjs */
  @Test
  void resultsToJson() {
    ContentDocument doc = doc(URI2);
    Element opts = options.getOptionsAsXml("match-test").orElseThrow();
    MatchResults actualXml = matcher.findDocumentMatchesByOptions(doc, MatchOptions.ofXml(opts), 1, 6, true);
    JsonNode actual = actualXml.toJson();
    // the top-level properties are text nodes, although the values are numeric
    assertTrue(actual.at("/results/total").isTextual());
    assertEquals("2", actual.at("/results/total").asText());
    assertEquals("6", actual.at("/results/page-length").asText());
    assertEquals("1", actual.at("/results/start").asText());
    assertEquals(2, actual.at("/results/result").size());
  }

  /** scoring.xqy */
  @Test
  void scoring() {
    assertScoreIsSumOfAddWeights(SCORE_OPTIONS_NAME);
    assertScoreIsSumOfAddWeights(SCORE_OPTIONS_NAME2);
  }

  private void assertScoreIsSumOfAddWeights(String optionsName) {
    ContentDocument doc = doc(URI2);
    Element opts = options.getOptionsAsXml(optionsName).orElseThrow();
    // fn:sum($options//*:add/@weight)
    double maxScore = Xml.descendants(opts).stream()
        .filter(e -> "add".equals(e.getLocalName()))
        .mapToDouble(e -> Double.parseDouble(e.getAttribute("weight")))
        .sum();
    MatchResults actual = matcher.findDocumentMatchesByOptionsName(doc, optionsName);
    List<MatchResults.Result> result =
        actual.results().stream().filter(r -> r.uri().equals("/source/3/doc3.xml")).toList();
    // $actual//result[@uri="/source/3/doc3.xml"]/@score/xs:int(.)
    assertEquals(1, result.size());
    assertEquals((int) maxScore, Integer.parseInt(result.get(0).scoreString()));
  }
}
