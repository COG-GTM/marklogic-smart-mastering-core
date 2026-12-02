package io.smartmastering.merging.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Ports of the marklogic-unit-test 0.12.0 assertions (test-helper.xqy) used by the original suites.
 */
public final class MlAssert {
  private MlAssert() {}

  /**
   * Parses an expected-result literal. Whitespace-only text is dropped, as XQuery boundary-space
   * stripping does for element constructors in the original test modules.
   */
  public static Element xml(String literal) {
    Document d = Xml.parse(literal);
    stripBoundarySpace(d.getDocumentElement());
    return d.getDocumentElement();
  }

  private static void stripBoundarySpace(Node n) {
    List<Node> remove = new ArrayList<>();
    for (Node c = n.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (Xml.isText(c) && c.getNodeValue().isBlank()) {
        remove.add(c);
      } else if (c instanceof Element) {
        stripBoundarySpace(c);
      }
    }
    remove.forEach(n::removeChild);
  }

  /**
   * test:assert-equal-xml: same name, same attributes, text nodes equal position by position after
   * whitespace normalization, and the same child elements in the same order.
   *
   * <p>One difference from the XQuery helper: names are compared as expanded names (namespace + local
   * name) where the helper compares fn:name, which also depends on the prefix.
   */
  public static void assertEqualXml(Element expected, Element actual) {
    if (expected == null) {
      fail("element not found in expected: " + path(actual));
    }
    assertEquals(Xml.clark(Xml.qname(expected)), Xml.clark(Xml.qname(actual)),
        "mismatched node name (expected=" + path(expected) + ", actual=" + path(actual) + ")");
    List<Attr> expectedAttrs = Xml.attributes(expected);
    List<Attr> actualAttrs = Xml.attributes(actual);
    assertEquals(expectedAttrs.size(), actualAttrs.size(), "mismatched attribute count (" + path(actual) + ")");
    for (Attr a : actualAttrs) {
      Attr match = null;
      for (Attr e : expectedAttrs) {
        if (Xml.sameName(Xml.qname(e), Xml.qname(a))) {
          match = e;
        }
      }
      if (match == null) {
        fail("attribute not found in expected: " + path(actual) + "/@" + a.getName());
      }
      assertEquals(match.getValue(), a.getValue(), "mismatched attribute text (" + path(actual) + "/@" + a.getName() + ")");
    }
    List<String> expectedText = directText(expected);
    List<String> actualText = directText(actual);
    for (int i = 0; i < actualText.size(); i++) {
      String e = i < expectedText.size() ? expectedText.get(i) : "";
      assertEquals(Xml.normalizeSpace(e), Xml.normalizeSpace(actualText.get(i)), "mismatched element text (" + path(actual) + ")");
    }
    // Stricter than test:assert-equal-xml, which only walks the text nodes of the actual element.
    assertEquals(Xml.normalizeSpace(String.join("", expectedText)), Xml.normalizeSpace(String.join("", actualText)),
        "mismatched element text (" + path(actual) + ")");
    List<Element> expectedChildren = Xml.children(expected);
    List<Element> actualChildren = Xml.children(actual);
    assertEquals(expectedChildren.size(), actualChildren.size(), "mismatched element count (" + path(actual) + ")");
    for (int i = 0; i < actualChildren.size(); i++) {
      assertEqualXml(expectedChildren.get(i), actualChildren.get(i));
    }
  }

  /**
   * assert-equal-xml for an element whose top-level children were written by iterating map:keys() in
   * MarkLogic, so the order of differently named children is hash order there. The first
   * {@code fixedPrefix} children are compared position by position. The remaining children are
   * compared name by name: for each element name the children with that name must equal the expected
   * ones in the same relative order. Only the interleaving of different names is left unchecked.
   */
  public static void assertEqualXmlKeyOrderFree(Element expected, Element actual, int fixedPrefix) {
    assertEquals(Xml.clark(Xml.qname(expected)), Xml.clark(Xml.qname(actual)), "mismatched node name");
    List<Element> expectedChildren = Xml.children(expected);
    List<Element> actualChildren = Xml.children(actual);
    assertEquals(expectedChildren.size(), actualChildren.size(), "mismatched element count (" + path(actual) + ")");
    for (int i = 0; i < fixedPrefix; i++) {
      assertEqualXml(expectedChildren.get(i), actualChildren.get(i));
    }
    Map<String, List<Element>> expectedByName = byName(expectedChildren.subList(fixedPrefix, expectedChildren.size()));
    Map<String, List<Element>> actualByName = byName(actualChildren.subList(fixedPrefix, actualChildren.size()));
    assertEquals(expectedByName.keySet(), actualByName.keySet(), "mismatched element names (" + path(actual) + ")");
    for (Map.Entry<String, List<Element>> e : expectedByName.entrySet()) {
      List<Element> act = actualByName.get(e.getKey());
      assertEquals(e.getValue().size(), act.size(), "mismatched count of " + e.getKey());
      for (int i = 0; i < act.size(); i++) {
        assertEqualXml(e.getValue().get(i), act.get(i));
      }
    }
  }

  private static Map<String, List<Element>> byName(List<Element> elements) {
    Map<String, List<Element>> out = new TreeMap<>();
    for (Element e : elements) {
      out.computeIfAbsent(Xml.clark(Xml.qname(e)), k -> new ArrayList<>()).add(e);
    }
    return out;
  }

  /** test:assert-same-values: equal after sorting both sides. */
  public static void assertSameValues(Collection<String> expected, Collection<String> actual) {
    List<String> e = new ArrayList<>(expected);
    List<String> a = new ArrayList<>(actual);
    e.sort(null);
    a.sort(null);
    assertEquals(e, a);
  }

  private static List<String> directText(Element e) {
    List<String> out = new ArrayList<>();
    for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
      if (Xml.isText(c)) {
        out.add(c.getNodeValue());
      }
    }
    return out;
  }

  private static String path(Node n) {
    StringBuilder sb = new StringBuilder();
    for (Node c = n; c instanceof Element; c = c.getParentNode()) {
      sb.insert(0, "/" + c.getNodeName());
    }
    return sb.toString();
  }
}
