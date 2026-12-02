package org.smartmastering.matching.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.smartmastering.matching.content.ContentDocument;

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
}
