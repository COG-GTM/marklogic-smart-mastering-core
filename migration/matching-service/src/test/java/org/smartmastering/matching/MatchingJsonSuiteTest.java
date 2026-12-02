package org.smartmastering.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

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
 * JUnit port of src/test/ml-modules/root/test/suites/matching-json. Each test method is one test module of the
 * suite, named after it; assertions and expected values are carried over unchanged.
 */
class MatchingJsonSuiteTest extends SuiteSupport {
  // lib/lib.xqy
  static final String URI1 = "/source/1/doc1.json";
  static final String URI2 = "/source/2/doc2.json";
  static final String URI3 = "/source/3/doc3.json";
  static final String URI4 = "/source/4/no-match.json";
  static final String MATCH_OPTIONS_NAME = "match-test";
  static final String SCORE_OPTIONS_NAME = "score-options";
  static final String SCORE_OPTIONS_NAME2 = "score-options2";

  static final Map<String, String> TEST_DATA = new LinkedHashMap<>();

  static {
    TEST_DATA.put(URI1, "doc1.json");
    TEST_DATA.put(URI2, "doc2.json");
    TEST_DATA.put(URI3, "doc3.json");
    TEST_DATA.put(URI4, "no-match.json");
  }

  @Override
  String suite() {
    return "matching-json";
  }

  /** suite-setup.xqy: the documents are inserted in a first transaction, the options saved in a second. */
  @BeforeAll
  void suiteSetup() {
    TEST_DATA.forEach((uri, file) -> documents.insert(uri, testFile(file), List.of(Matcher.CONTENT_COLL)));
    options.saveOptions(MATCH_OPTIONS_NAME, testFile("match-options.xml"));
    options.saveOptions(SCORE_OPTIONS_NAME, testFile("scoring-options.xml"));
    options.saveOptions(SCORE_OPTIONS_NAME2, testFile("scoring-options2.xml"));
  }

  /** suite-teardown.xqy (the two dictionaries it deletes are removed with the options here). */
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
    // setup.xqy creates a block. Remove it.
    blocks.allowMatch(uri2, uri1);
    // Blocks should be gone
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
    ContentDocument doc = doc(URI2);
    MatchResults actual = matcher.findDocumentMatchesByOptionsName(doc, MATCH_OPTIONS_NAME);

    List<MatchResults.Result> defMatch = withThreshold(actual, "Definitive Match");
    assertSameValues(List.of(URI3), uris(defMatch));
    assertEquals(1, defMatch.size());
    assertEquals(1, defMatch.stream().filter(r -> r.action().equals(MERGE_ACTION)).count());
    assertTrue(defMatch.stream().allMatch(r -> r.matches() == null));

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
    Map<String, String> expectedScores = Map.of(URI1, "70", URI3, "75");
    MatchResults actual = matcher.findDocumentMatchesByOptionsName(doc, MATCH_OPTIONS_NAME, true);

    // Ensure that every result has a match on PersonGivenName, even if one is found via double metaphone
    assertTrue(actual.results().stream()
        .allMatch(r -> String.join("", r.matches()).contains("PersonGivenName")));
    // Ensure correct scores
    for (MatchResults.Result result : actual.results()) {
      assertEquals(result.uri() + ":" + expectedScores.get(result.uri()), result.uri() + ":" + result.scoreString());
    }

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

  /** json-options-round-trip.xqy */
  @Test
  void jsonOptionsRoundTrip() throws Exception {
    JsonNode optionsJson = JSON.readTree(testFile("match-options.json"));
    // Save JSON options, which will get them written as XML
    options.saveOptions("json-options", optionsJson);
    // Retrieve options, requesting JSON format, so they will be converted back to JSON.
    JsonNode expected = JSON.readTree(testFile("match-options.json"));
    JsonNode actual = options.getOptionsAsJson("json-options").orElseThrow();
    assertEquals(expected, actual);
  }

  /** match-response.xqy */
  @Test
  void matchResponse() {
    ContentDocument doc = doc(URI2);
    MatchOptions opts = MatchOptions.ofXml(options.getOptionsAsXml(MATCH_OPTIONS_NAME).orElseThrow());

    // test page length gt # of results
    MatchResults actual = matcher.findDocumentMatchesByOptions(doc, opts, 1, 6, true);
    assertEquals(6, actual.pageLength());
    assertEquals(2, actual.results().size());
    assertEquals(1, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 0);

    // test page length < # of results
    actual = matcher.findDocumentMatchesByOptions(doc, opts, 1, 2, true);
    assertEquals(2, actual.pageLength());
    assertEquals(2, actual.results().size());
    assertEquals(1, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 0);

    // test last page
    actual = matcher.findDocumentMatchesByOptions(doc, opts, 5, 2, true);
    assertEquals(2, actual.pageLength());
    assertEquals(0, actual.results().size());
    assertEquals(5, actual.start());
    assertEquals(2, actual.total());
    assertIndexes(actual, 4);

    // test no results
    doc = doc(URI4);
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

  /** matchViaJSONRest.sjs */
  @Test
  void matchViaJsonRest() throws Exception {
    HttpResponse<String> response = postSmMatch("rs:options=" + MATCH_OPTIONS_NAME,
        "{\"document\": {\"PersonSurName\": \"JONES\", \"PersonGivenName\": \"LYNDSEY\"}}");
    JsonNode resp = JSON.readTree(response.body());
    assertTrue(resp.at("/results/total").isTextual());
    assertEquals("3", resp.at("/results/total").asText());
  }

  /** options-to-json.sjs */
  @Test
  void optionsToJson() {
    JsonNode actual = options.getOptionsAsJson(MATCH_OPTIONS_NAME).orElseThrow();
    assertEquals("200", actual.at("/options/tuning/maxScan").asText());
    assertEquals(7, actual.at("/options/propertyDefs/properties").size());
    assertEquals(2, actual.at("/options/algorithms").size());
    assertEquals(7, actual.at("/options/scoring/add").size());
    assertEquals(2, actual.at("/options/scoring/expand").size());

    for (JsonNode add : actual.at("/options/scoring/add")) {
      assertTrue(add.hasNonNull("propertyName"));
      String propertyName = add.get("propertyName").asText();
      if (propertyName.equals("ssn")) {
        assertTrue(add.get("weight").isTextual());
        assertEquals("50", add.get("weight").asText());
      } else if (List.of("last-name", "first-name", "addr1", "city", "state", "zip").contains(propertyName)) {
        // all's well
      } else {
        fail("Unexpected scoring.add.propertyName=" + propertyName);
      }
    }

    for (JsonNode expand : actual.at("/options/scoring/expand")) {
      assertTrue(expand.hasNonNull("propertyName"));
      String propertyName = expand.get("propertyName").asText();
      if (propertyName.equals("first-name")) {
        assertEquals("dbl-metaphone", expand.get("algorithmRef").asText());
        assertTrue(expand.get("weight").isTextual());
        assertEquals("12", expand.get("weight").asText());
        assertEquals("fname-dictionary.xml", expand.get("dictionary").asText());
        assertTrue(expand.get("distanceThreshold").isTextual());
        assertEquals("100", expand.get("distanceThreshold").asText());
      } else if (propertyName.equals("last-name")) {
        // all's well
      } else {
        fail("Unexpected scoring.expand.propertyName=" + propertyName);
      }
    }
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
    List<MatchResults.Result> result = actual.results().stream().filter(r -> r.uri().equals(URI3)).toList();
    // $actual//result[@uri=$lib:URI3]/@score/xs:int(.)
    assertEquals(1, result.size());
    assertEquals((int) maxScore, Integer.parseInt(result.get(0).scoreString()));
  }
}
