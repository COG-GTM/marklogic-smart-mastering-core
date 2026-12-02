package org.smartmastering.matching.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * A parsed XML or JSON document, flattened into the two views the matcher needs: every named node with its
 * string value (source of property values, as in match-impl:values-by-qname) and every scalar leaf with its
 * path (what value/range queries are evaluated against, as cts:contains and cts:walk did).
 */
public final class ContentDocument {
  public static final String ES_NS = "http://marklogic.com/entity-services";
  private static final int MAX_XML_DEPTH = 256;
  private static final ObjectMapper JSON = Json.MAPPER;

  /** type: 'x' XML element text; JSON scalars are 's' string, 'n' number, 'b' boolean. */
  public record Leaf(String name, String text, char type, boolean inInstance, String path) {}

  public record Named(String name, String text) {}

  private final String uri;
  private final boolean json;
  private final List<Leaf> leaves = new ArrayList<>();
  private final List<Named> named = new ArrayList<>();

  private ContentDocument(String uri, boolean json) {
    this.uri = uri;
    this.json = json;
  }

  public static ContentDocument parse(String uri, String content) {
    String trimmed = content.stripLeading();
    try {
      if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
        return fromJson(uri, JSON.readTree(content));
      }
      return fromXml(uri, parseXml(content));
    } catch (Exception e) {
      throw new IllegalArgumentException("Document is neither well-formed XML nor JSON: " + e.getMessage(), e);
    }
  }

  public static Element parseXml(String content) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    // The document is walked recursively; bound the nesting so a request cannot exhaust the stack.
    f.setAttribute("jdk.xml.maxElementDepth", MAX_XML_DEPTH);
    return f.newDocumentBuilder().parse(new InputSource(new StringReader(content))).getDocumentElement();
  }

  public static ContentDocument fromXml(String uri, Element root) {
    ContentDocument d = new ContentDocument(uri, false);
    d.walkXml(root, root.getParentNode() instanceof Element ? "" : docPrefix(uri), false, 1, 1);
    return d;
  }

  public static ContentDocument fromJson(String uri, JsonNode root) {
    ContentDocument d = new ContentDocument(uri, true);
    d.walkJson(root, docPrefix(uri), false);
    return d;
  }

  /**
   * xdmp:path writes a prefix only for namespaces bound in the calling module (matcher-impl.xqy binds es, sm and
   * matcher) and falls back to the *: wildcard for every other namespace.
   */
  private static String pathPrefix(String ns) {
    if (ns == null || ns.isEmpty()) return "";
    return switch (ns) {
      case ES_NS -> "es:";
      case "http://marklogic.com/smart-mastering" -> "sm:";
      case "http://marklogic.com/smart-mastering/matcher" -> "matcher:";
      default -> "*:";
    };
  }

  private static String docPrefix(String uri) {
    return uri == null ? "" : "fn:doc(\"" + uri + "\")";
  }

  public static String clark(String ns, String local) {
    return "{" + (ns == null ? "" : ns) + "}" + local;
  }

  /**
   * Every ancestor keeps a copy of its descendants' text and every leaf keeps its full path, so a deep or wide
   * document retains far more than its own size. The
   * total is bounded so that one document cannot exhaust the heap.
   */
  private static final long MAX_RETAINED_CHARS = 64L * 1024 * 1024;
  private long retainedChars;

  private void retain(Named n) {
    charge(n.name().length() + n.text().length());
    named.add(n);
  }

  private void keep(Leaf l) {
    charge(l.name().length() + l.text().length() + l.path().length());
    leaves.add(l);
  }

  private void charge(long chars) {
    retainedChars += chars;
    if (retainedChars > MAX_RETAINED_CHARS) {
      throw new IllegalArgumentException("The document is too large or too deeply nested to be matched");
    }
  }

  private void walkXml(Element e, String parentPath, boolean inInstance, int position, int sameNameSiblings) {
    String ns = e.getNamespaceURI();
    String step = pathPrefix(ns) + e.getLocalName() + (sameNameSiblings > 1 ? "[" + position + "]" : "");
    String path = parentPath + "/" + step;
    String name = clark(ns, e.getLocalName());
    String text = e.getTextContent();
    retain(new Named(name, text));
    List<Element> children = new ArrayList<>();
    for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element c) children.add(c);
    }
    if (children.isEmpty()) {
      if (!normalizeSpace(text).isEmpty()) keep(new Leaf(name, text, 'x', inInstance, path + "/text()"));
      return;
    }
    charge(path.length());
    boolean childInInstance = inInstance || (ES_NS.equals(ns) && "instance".equals(e.getLocalName()));
    Map<String, Integer> totals = new HashMap<>();
    for (Element c : children) totals.merge(clark(c.getNamespaceURI(), c.getLocalName()), 1, Integer::sum);
    Map<String, Integer> seen = new HashMap<>();
    for (Element c : children) {
      int pos = seen.merge(clark(c.getNamespaceURI(), c.getLocalName()), 1, Integer::sum);
      walkXml(c, path, childInInstance, pos, totals.get(clark(c.getNamespaceURI(), c.getLocalName())));
    }
  }

  private void walkJson(JsonNode node, String path, boolean inInstance) {
    if (node.isObject()) {
      node.fields().forEachRemaining(f -> {
        String key = f.getKey();
        JsonNode v = f.getValue();
        boolean childInInstance = inInstance || "instance".equals(key);
        if (v.isArray()) {
          int i = 0;
          for (JsonNode item : v) {
            i++;
            walkJsonValue(key, item, path, path + "/" + key + "[" + i + "]", "[" + i + "]", childInInstance);
          }
        } else {
          walkJsonValue(key, v, path, path + "/" + key, "", childInInstance);
        }
      });
    } else if (node.isArray()) {
      for (JsonNode item : node) walkJson(item, path, inInstance);
    }
  }

  private void walkJsonValue(String key, JsonNode v, String parentPath, String objectPath, String position,
                             boolean inInstance) {
    String name = clark("", key);
    if (v.isNull()) return;
    if (v.isContainerNode()) {
      retain(new Named(name, jsonText(v)));
      charge(objectPath.length());
      walkJson(v, objectPath, inInstance);
    } else if (v.isNumber()) {
      retain(new Named(name, Json.numberText(v)));
      keep(new Leaf(name, Json.numberText(v), 'n', inInstance, parentPath + "/number-node(\"" + key + "\")" + position));
    } else if (v.isBoolean()) {
      retain(new Named(name, v.asText()));
      keep(new Leaf(name, v.asText(), 'b', inInstance, parentPath + "/boolean-node(\"" + key + "\")" + position));
    } else {
      retain(new Named(name, v.asText()));
      if (!normalizeSpace(v.asText()).isEmpty()) {
        keep(new Leaf(name, v.asText(), 's', inInstance, parentPath + "/text(\"" + key + "\")" + position));
      }
    }
  }

  private static String jsonText(JsonNode v) {
    if (v.isValueNode()) return v.isNull() ? "" : v.isNumber() ? Json.numberText(v) : v.asText();
    StringBuilder sb = new StringBuilder();
    v.elements().forEachRemaining(c -> sb.append(jsonText(c)));
    return sb.toString();
  }

  public static String normalizeSpace(String s) {
    return s == null ? "" : s.strip().replaceAll("\\s+", " ");
  }

  /** Distinct, whitespace-normalized, non-empty string values of every node with this name, in document order. */
  public List<String> values(String name) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (Named n : named) {
      if (n.name().equals(name)) {
        String v = normalizeSpace(n.text());
        if (!v.isEmpty()) out.add(v);
      }
    }
    return new ArrayList<>(out);
  }

  public String uri() { return uri; }
  public boolean isJson() { return json; }
  public List<Leaf> leaves() { return leaves; }
  public List<Named> named() { return named; }
}
