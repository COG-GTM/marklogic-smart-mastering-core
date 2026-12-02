package org.smartmastering.matching.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.smartmastering.matching.Matcher;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.search.SearchIndex;

/** Not part of the ported suites: guards for behaviour the suites do not reach. */
class TermsTest {

  @Test
  void numberKeysAreExactForLargeIntegers() {
    // Both round to the same double.
    assertNotEquals(Terms.numberKey("9007199254740993"), Terms.numberKey("9007199254740992"));
    assertEquals(Terms.numberKey("1"), Terms.numberKey("1.0"));
    assertEquals(Terms.numberKey("100"), Terms.numberKey("1e2"));
    assertEquals("0", Terms.numberKey("-0.0"));
    assertNull(Terms.numberKey("12a"));
    assertNull(Terms.numberKey(""));
  }

  @Test
  void wildcardMatch() {
    assertTrue(Terms.wildcardMatch("18505-*", "18505-1234"));
    assertFalse(Terms.wildcardMatch("18505-*", "18505"));
    assertTrue(Terms.wildcardMatch("a?c*", "abcdef"));
    // A stored value that itself contains wildcard characters.
    assertTrue(Terms.wildcardMatch("18505-*", "18505-****"));
    assertFalse(Terms.wildcardMatch("a?c", "ac"));
    // Would take minutes with a backtracking regex.
    assertFalse(Terms.wildcardMatch("*a*a*a*a*a*a*a*a*a*a*a*a*a*a*b", "a".repeat(5000)));
  }

  @Test
  void wildcardCharactersInOrdinaryValuesAreLiteral() {
    ContentDocument doc = ContentDocument.parse("/a.xml", "<r><name>AB</name></r>");
    Query.Value literal = new Query.Value("{}name", false, List.of("A*"), 1, false);
    Query.Value pattern = new Query.Value("{}name", false, List.of("A*"), 1, true);
    assertFalse(QueryEvaluator.contains(doc, literal, false));
    assertTrue(QueryEvaluator.contains(doc, pattern, false));
  }

  @Test
  void deeplyNestedXmlIsRejected() {
    String xml = "<a>".repeat(5000) + "</a>".repeat(5000);
    assertThrows(IllegalArgumentException.class, () -> ContentDocument.parse("/deep.xml", xml));
  }

  @Test
  void equalJsonNumbersHaveEqualKeysHoweverWritten() {
    ContentDocument a = ContentDocument.parse("/a.json", "{\"id\": 9007199254740993.0}");
    ContentDocument b = ContentDocument.parse("/b.json", "{\"id\": 9007199254740993}");
    assertEquals(Terms.numberKey(a.leaves().get(0).text()), Terms.numberKey(b.leaves().get(0).text()));
  }

  @Test
  void trailingJsonContentIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> ContentDocument.parse("/a.json", "{} {}"));
  }

  @Test
  void jsonArrayItemsHaveDistinctPaths() {
    ContentDocument doc = ContentDocument.parse("/a.json", "{\"tags\": [\"x\", \"y\"]}");
    assertEquals(2, doc.leaves().stream().map(ContentDocument.Leaf::path).distinct().count());
  }

  @Test
  void unreachableCombinationsAreNotEnumerated() {
    record W(double weight) implements Matcher.Weighted {}
    List<W> rules = new java.util.ArrayList<>();
    for (int i = 0; i < 20; i++) rules.add(new W(1));
    // 2^20 subsets, none of which reaches 21: answered without exhausting the step budget.
    assertTrue(Matcher.filterForRequiredQueries(rules, 0, 21, List.<W>of()).isEmpty());
    // Pruning does not change what is found.
    assertEquals(2, Matcher.filterForRequiredQueries(List.of(new W(2), new W(1), new W(1)), 0, 3, List.<W>of()).size());
  }

  @Test
  void longValuesKeepAnIndexTerm() {
    String a = "a".repeat(9000);
    assertEquals("abc", SearchIndex.term("abc"));
    assertEquals(SearchIndex.term(a), SearchIndex.term(a));
    assertNotEquals(SearchIndex.term(a), SearchIndex.term(a + "b"));
    assertTrue(SearchIndex.term(a).length() < 100);
  }
}
