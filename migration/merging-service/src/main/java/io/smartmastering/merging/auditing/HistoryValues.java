package io.smartmastering.merging.auditing;

import com.fasterxml.jackson.databind.JsonNode;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.w3c.dom.Node;

/** history:normalize-value-for-tracing: the text recorded for a value in the audit trail. */
public final class HistoryValues {
  private HistoryValues() {}

  private record Leaf(String nameKey, String parentKey, String text) {}

  private static final Comparator<Leaf> ORDER =
      Comparator.comparing((Leaf l) -> l.nameKey()).thenComparing(l -> l.parentKey());

  /**
   * XML value: its text nodes ordered by the name of their parent element, joined by a space and
   * whitespace-normalized. A value with no text nodes contributes its own string value.
   */
  public static String normalizeValueForTracing(Node value) {
    List<Leaf> leaves = new ArrayList<>();
    if (!Xml.isText(value)) {
      for (Node t : Xml.textNodes(value)) {
        Node parent = t.getParentNode();
        // A text node has no name, so the first sort key is empty and the parent name decides.
        leaves.add(new Leaf("", parent == null || parent.getLocalName() == null ? "" : Xml.clark(Xml.qname(parent)),
            t.getNodeValue()));
      }
    }
    if (leaves.isEmpty()) {
      return Xml.normalizeSpace(Xml.string(value));
    }
    return join(leaves);
  }

  /**
   * JSON value: its string, number and boolean leaves ordered by property name, then by the name of
   * the enclosing property.
   */
  public static String normalizeValueForTracing(JsonNode value) {
    List<Leaf> leaves = new ArrayList<>();
    collect(value, "", "", leaves, true);
    if (leaves.isEmpty()) {
      return Xml.normalizeSpace(value.isValueNode() ? value.asText() : "");
    }
    return join(leaves);
  }

  private static void collect(JsonNode node, String name, String parentName, List<Leaf> out, boolean isRoot) {
    if (node.isObject()) {
      node.fields().forEachRemaining(e -> collect(e.getValue(), e.getKey(), name, out, false));
    } else if (node.isArray()) {
      // Array members carry the name of the array property.
      node.forEach(member -> collect(member, name, parentName, out, false));
    } else if (!isRoot && (node.isTextual() || node.isNumber() || node.isBoolean())) {
      out.add(new Leaf(name, parentName, node.asText()));
    }
  }

  private static String join(List<Leaf> leaves) {
    List<Leaf> sorted = new ArrayList<>(leaves);
    sorted.sort(ORDER);
    StringBuilder sb = new StringBuilder();
    for (Leaf l : sorted) {
      if (sb.length() > 0) {
        sb.append(' ');
      }
      sb.append(l.text());
    }
    return Xml.normalizeSpace(sb.toString());
  }
}
