package org.smartmastering.matching.options;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.query.IndexReference;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Port of the conversions in matcher-impl/options-impl.xqy: opt-impl:options-from-json and
 * opt-impl:options-to-json. As in MarkLogic, the XML form is canonical and is what gets stored and compiled.
 * The generic element/object conversion replaces json:transform-to-json-object and json:transform-from-json with
 * the "custom" configuration from opt-impl:_options-json-config.
 */
public final class OptionsCodec {
  public static final String MATCHER_NS = "http://marklogic.com/smart-mastering/matcher";
  public static final String CTS_NS = "http://marklogic.com/cts";
  private static final ObjectMapper JSON = new ObjectMapper();

  /** "array-element-names" */
  private static final Set<String> ARRAY_ELEMENTS =
      Set.of("algorithm", "threshold", "property", "reduce", "add", "expand", "results", "zip");
  /** "attribute-names" */
  private static final Set<String> ATTRIBUTES = Set.of("name", "localname", "namespace", "function", "origin", "at",
      "property-name", "propertyName", "weight", "above", "label", "algorithm-ref", "algorithmRef");
  private static final List<String> REFERENCE_ELEMENTS =
      List.of("json-property-reference", "element-reference", "path-reference", "field-reference");

  private OptionsCodec() {}

  public static Element parseXml(String xml) {
    try {
      return ContentDocument.parseXml(xml);
    } catch (Exception e) {
      throw new IllegalArgumentException("Match options are not well-formed XML: " + e.getMessage(), e);
    }
  }

  // ---------------------------------------------------------------- JSON -> XML

  /** opt-impl:options-from-json. $json is the object that has an "options" property. */
  public static Element fromJson(JsonNode json) {
    JsonNode root = json.path("options");
    Document dom = newDocument();
    Element options = el(dom, "options");
    dom.appendChild(options);
    if (root.has("targetEntity")) text(options, "target-entity", root.get("targetEntity"));
    if (root.has("dataFormat")) text(options, "data-format", root.get("dataFormat"));

    Element defs = append(options, "property-defs");
    JsonNode defsJson = root.path("propertyDefs");
    for (String key : List.of("properties", "property")) {
      for (JsonNode p : each(defsJson.get(key))) {
        Element property = append(defs, "property");
        property.setAttribute("namespace", string(p.get("namespace")));
        property.setAttribute("localname", string(p.get("localname")));
        property.setAttribute("name", string(p.get("name")));
        for (JsonNode ref : each(p.get("indexReferences"))) referenceFromJson(property, ref);
      }
    }

    Element collections = append(options, "collections");
    JsonNode content = root.path("collections").get("content");
    if (content != null && content.isNull()) {
      append(collections, "content").setAttribute("none", "true");
    } else {
      for (JsonNode c : each(content)) text(collections, "content", c);
    }

    Element algorithms = append(options, "algorithms");
    for (JsonNode a : functionRefs(root.get("algorithms"), "algorithm")) {
      functionRefAttributes(append(algorithms, "algorithm"), a);
    }

    Element scoring = append(options, "scoring");
    if (root.has("scoring")) fields(scoring, root.get("scoring"));

    Element actions = append(options, "actions");
    for (JsonNode a : functionRefs(root.get("actions"), "action")) {
      Element action = append(actions, "action");
      functionRefAttributes(action, a);
      fieldsExcept(action, a, Set.of("name", "function", "namespace", "at"));
    }

    Element thresholds = append(options, "thresholds");
    for (JsonNode t : functionRefs(root.get("thresholds"), "threshold")) {
      Element threshold = append(thresholds, "threshold");
      threshold.setAttribute("label", string(t.get("label")));
      threshold.setAttribute("above", string(t.get("above")));
      if (t.has("action")) threshold.setAttribute("action", string(t.get("action")));
      fieldsExcept(threshold, t, Set.of("label", "above", "action"));
    }

    JsonNode maxScan = root.path("tuning").get("maxScan");
    if (maxScan != null) text(append(options, "tuning"), "max-scan", maxScan);
    return options;
  }

  /** $root/(array-node("x")/object-node() | x/y): either an array of objects or an object wrapping one. */
  private static List<JsonNode> functionRefs(JsonNode node, String wrapped) {
    if (node == null) return List.of();
    if (node.isArray()) return each(node);
    return each(node.get(wrapped));
  }

  private static void functionRefAttributes(Element e, JsonNode json) {
    e.setAttribute("name", string(json.get("name")));
    for (String a : List.of("function", "namespace", "at")) {
      if (json.has(a)) e.setAttribute(a, string(json.get(a)));
    }
  }

  private static void fields(Element parent, JsonNode object) {
    fieldsExcept(parent, object, Set.of());
  }

  private static void fieldsExcept(Element parent, JsonNode object, Set<String> skip) {
    if (object == null || !object.isObject()) return;
    for (Iterator<Map.Entry<String, JsonNode>> it = object.fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> f = it.next();
      if (!skip.contains(f.getKey())) genericFromJson(parent, f.getKey(), f.getValue());
    }
  }

  private static void genericFromJson(Element parent, String key, JsonNode value) {
    if (value.isArray()) {
      for (JsonNode item : value) genericFromJson(parent, key, item);
    } else if (key.equals("_value")) {
      parent.appendChild(parent.getOwnerDocument().createTextNode(string(value)));
    } else if (value.isObject()) {
      fields(append(parent, kebab(key)), value);
    } else if (ATTRIBUTES.contains(key) && !value.isNull()) {
      parent.setAttribute(kebab(key), string(value));
    } else {
      text(parent, kebab(key), value);
    }
  }

  private static void referenceFromJson(Element property, JsonNode ref) {
    for (Iterator<Map.Entry<String, JsonNode>> it = ref.fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> kind = it.next();
      Element e = property.getOwnerDocument().createElementNS(CTS_NS, "cts:" + kebab(kind.getKey()));
      property.appendChild(e);
      for (Iterator<Map.Entry<String, JsonNode>> fit = kind.getValue().fields(); fit.hasNext(); ) {
        Map.Entry<String, JsonNode> f = fit.next();
        // A reference is not nullable unless it says so; MarkLogic leaves the default out of the XML form.
        if (f.getKey().equals("nullable") && !f.getValue().asBoolean()) continue;
        String name = f.getKey().equals("namespaceURI") ? "namespace-uri" : kebab(f.getKey());
        Element c = property.getOwnerDocument().createElementNS(CTS_NS, "cts:" + name);
        c.setTextContent(string(f.getValue()));
        e.appendChild(c);
      }
    }
  }

  // ---------------------------------------------------------------- XML -> JSON

  /** opt-impl:options-to-json */
  public static ObjectNode toJson(Element options) {
    ObjectNode out = JSON.createObjectNode();
    Element targetEntity = Xml.child(options, "target-entity");
    if (targetEntity != null) out.put("targetEntity", targetEntity.getTextContent());
    Element dataFormat = Xml.child(options, "data-format");
    if (dataFormat != null) out.put("dataFormat", dataFormat.getTextContent());

    ArrayNode properties = out.putObject("propertyDefs").putArray("properties");
    for (Element p : Xml.children(Xml.child(options, "property-defs"), "property")) {
      ObjectNode o = properties.addObject();
      o.put("namespace", p.getAttribute("namespace"));
      o.put("localname", p.getAttribute("localname"));
      o.put("name", p.getAttribute("name"));
      List<Element> refs = referenceElements(p);
      if (!refs.isEmpty()) {
        ArrayNode arr = o.putArray("indexReferences");
        refs.forEach(r -> arr.add(referenceToJson(r)));
      }
    }

    ArrayNode algorithms = out.putArray("algorithms");
    for (Element a : Xml.children(Xml.child(options, "algorithms"), "algorithm")) {
      ObjectNode o = algorithms.addObject();
      o.put("name", a.getAttribute("name"));
      for (String attr : List.of("function", "namespace", "at")) {
        if (a.hasAttribute(attr)) o.put(attr, a.getAttribute(attr));
      }
    }

    List<Element> content = Xml.children(Xml.child(options, "collections"), "content");
    if (!content.isEmpty()) {
      ObjectNode collections = out.putObject("collections");
      if (content.stream().anyMatch(c -> "true".equals(c.getAttribute("none")))) {
        collections.putNull("content");
      } else {
        ArrayNode arr = collections.putArray("content");
        content.forEach(c -> arr.add(c.getTextContent()));
      }
    }

    Element scoring = Xml.child(options, "scoring");
    if (scoring != null) out.set("scoring", genericToJson(scoring));
    out.set("actions", childArray(Xml.child(options, "actions"), "action"));
    out.set("thresholds", childArray(Xml.child(options, "thresholds"), "threshold"));
    Element tuning = Xml.child(options, "tuning");
    if (tuning != null) out.set("tuning", genericToJson(tuning));

    ObjectNode wrapper = JSON.createObjectNode();
    wrapper.set("options", out);
    return wrapper;
  }

  private static ArrayNode childArray(Element parent, String localName) {
    ArrayNode arr = JSON.createArrayNode();
    for (Element c : Xml.children(parent, localName)) arr.add(genericToJson(c));
    return arr;
  }

  private static JsonNode genericToJson(Element e) {
    NamedNodeMap attrs = e.getAttributes();
    List<Element> kids = Xml.children(e);
    Map<String, String> attributes = new LinkedHashMap<>();
    for (int i = 0; i < attrs.getLength(); i++) {
      Node a = attrs.item(i);
      if (!a.getNodeName().startsWith("xmlns")) attributes.put(camel(a.getLocalName()), a.getNodeValue());
    }
    if (attributes.isEmpty() && kids.isEmpty()) {
      return JSON.getNodeFactory().textNode(e.getTextContent());
    }
    ObjectNode o = JSON.createObjectNode();
    attributes.forEach(o::put);
    Map<String, List<Element>> grouped = new LinkedHashMap<>();
    for (Element k : kids) grouped.computeIfAbsent(k.getLocalName(), x -> new ArrayList<>()).add(k);
    grouped.forEach((name, group) -> {
      if (ARRAY_ELEMENTS.contains(name) || group.size() > 1) {
        ArrayNode arr = o.putArray(camel(name));
        group.forEach(g -> arr.add(genericToJson(g)));
      } else {
        o.set(camel(name), genericToJson(group.get(0)));
      }
    });
    if (kids.isEmpty() && !e.getTextContent().isBlank()) o.put("_value", e.getTextContent());
    return o;
  }

  private static ObjectNode referenceToJson(Element ref) {
    ObjectNode fields = JSON.createObjectNode();
    for (Element c : Xml.children(ref)) {
      String local = c.getLocalName();
      if (local.equals("nullable")) continue;
      fields.put(local.equals("namespace-uri") ? "namespaceURI" : camel(local), c.getTextContent());
    }
    Element nullable = Xml.child(ref, "nullable");
    fields.put("nullable", nullable != null && "true".equals(nullable.getTextContent().strip()));
    ObjectNode out = JSON.createObjectNode();
    out.set(camel(ref.getLocalName()), fields);
    return out;
  }

  // ---------------------------------------------------------------- index references

  public static List<Element> referenceElements(Element propertyDef) {
    List<Element> out = new ArrayList<>();
    for (Element c : Xml.children(propertyDef)) {
      if (CTS_NS.equals(c.getNamespaceURI()) && REFERENCE_ELEMENTS.contains(c.getLocalName())) out.add(c);
    }
    return out;
  }

  /** cts:reference-parse for the reference kinds the new stack can evaluate. */
  public static IndexReference parseReference(Element ref) {
    String scalarType = childText(ref, "scalar-type");
    String collation = childText(ref, "collation");
    boolean nullable = "true".equals(childText(ref, "nullable"));
    return switch (ref.getLocalName()) {
      case "element-reference" -> new IndexReference(IndexReference.Kind.ELEMENT,
          childText(ref, "namespace-uri") == null ? "" : childText(ref, "namespace-uri"),
          childText(ref, "localname"), scalarType, collation, nullable);
      case "json-property-reference" -> new IndexReference(IndexReference.Kind.JSON_PROPERTY, "",
          childText(ref, "property"), scalarType, collation, nullable);
      default -> throw new IllegalArgumentException(
          "cts:" + ref.getLocalName() + " is not supported by the migrated matcher; use an element or JSON property reference");
    };
  }

  private static String childText(Element e, String localName) {
    Element c = Xml.child(e, localName);
    return c == null ? null : c.getTextContent().strip();
  }

  // ---------------------------------------------------------------- helpers

  private static Document newDocument() {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setNamespaceAware(true);
      return f.newDocumentBuilder().newDocument();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static Element el(Document dom, String localName) {
    return dom.createElementNS(MATCHER_NS, localName);
  }

  private static Element append(Element parent, String localName) {
    Element e = el(parent.getOwnerDocument(), localName);
    parent.appendChild(e);
    return e;
  }

  private static void text(Element parent, String localName, JsonNode value) {
    append(parent, localName).setTextContent(string(value));
  }

  private static String string(JsonNode n) {
    return n == null || n.isNull() ? "" : n.asText();
  }

  private static List<JsonNode> each(JsonNode n) {
    List<JsonNode> out = new ArrayList<>();
    if (n == null || n.isNull() || n.isMissingNode()) return out;
    if (n.isArray()) n.forEach(out::add);
    else out.add(n);
    return out;
  }

  /** propertyName -> property-name */
  static String kebab(String camel) {
    return camel.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(java.util.Locale.ROOT);
  }

  /** property-name -> propertyName */
  static String camel(String kebab) {
    StringBuilder sb = new StringBuilder();
    boolean upper = false;
    for (char c : kebab.toCharArray()) {
      if (c == '-') {
        upper = true;
      } else {
        sb.append(upper ? Character.toUpperCase(c) : c);
        upper = false;
      }
    }
    return sb.toString();
  }
}
