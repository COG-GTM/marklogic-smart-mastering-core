package io.smartmastering.merging.survivorship;

import io.smartmastering.merging.model.PropertyDef;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Port of survivorship/merging/standard.xqy: the default survivorship rule.
 *
 * <p>Values that are equal or that complement each other are first condensed into one value that
 * carries all of their sources. The remaining values are ranked by weight (the larger of the length
 * weight and the summed source weights), then by source weight, then by source timestamp, newest
 * first. The first max-values survive.
 */
public final class StandardAlgorithm {
  private StandardAlgorithm() {}

  private static final int DEFAULT_LIMIT = 99;

  /** merging:standard. */
  public static List<PropertyDef> standard(QName propertyName, List<PropertyDef> allProperties, Element spec) {
    List<PropertyDef> condensed = condense(allProperties);

    // Sources ranked by configured weight then timestamp; only the first max-sources may contribute.
    List<Source> distinctSources = new ArrayList<>();
    Set<Source> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    for (PropertyDef p : condensed) {
      for (Source s : p.sources()) {
        if (seen.add(s)) {
          distinctSources.add(s);
        }
      }
    }
    Comparator<Source> sourceOrder = Comparator
        .comparingDouble((Source s) -> firstSourceWeight(spec, s, 0d)).reversed()
        .thenComparing((a, b) -> compareDateDescending(sourceDateTime(List.of(a)), sourceDateTime(List.of(b))));
    List<Source> ranked = new ArrayList<>(distinctSources);
    ranked.sort(sourceOrder);
    int maxSources = intAttr(spec, "max-sources", DEFAULT_LIMIT);
    Set<Source> selected = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    selected.addAll(ranked.subList(0, Math.min(Math.max(maxSources, 0), ranked.size())));

    double lengthWeight = lengthWeight(spec);
    int maxLength = 0;
    if (lengthWeight > 0) {
      for (PropertyDef p : condensed) {
        for (Node v : p.values()) {
          maxLength = Math.max(maxLength, joinedTextLength(List.of(v)));
        }
      }
    }

    record Ranked(PropertyDef property, double weight, double sourceScore, XMLGregorianCalendar dateTime) {}
    List<Ranked> rankedProps = new ArrayList<>();
    for (PropertyDef p : condensed) {
      boolean contributes = false;
      for (Source s : p.sources()) {
        if (selected.contains(s)) {
          contributes = true;
          break;
        }
      }
      if (!contributes) {
        continue;
      }
      double lengthScore = lengthWeight > 0 && joinedTextLength(p.values()) == maxLength ? lengthWeight : 0d;
      double sourceScore = 0d;
      for (Source s : p.sources()) {
        sourceScore += firstSourceWeight(spec, s, 0d);
      }
      rankedProps.add(new Ranked(p, Math.max(lengthScore, sourceScore), sourceScore, sourceDateTime(p.sources())));
    }
    // List.sort is stable, matching "stable order by".
    rankedProps.sort(Comparator
        .comparingDouble((Ranked r) -> r.weight()).reversed()
        .thenComparing(Comparator.comparingDouble((Ranked r) -> r.sourceScore()).reversed())
        .thenComparing((a, b) -> compareDateDescending(a.dateTime(), b.dateTime())));

    int maxValues = intAttr(spec, "max-values", DEFAULT_LIMIT);
    List<PropertyDef> out = new ArrayList<>();
    for (int i = 0; i < rankedProps.size() && i < maxValues; i++) {
      out.add(rankedProps.get(i).property());
    }
    return out;
  }

  /** Descending order with missing timestamps last ("empty least"). */
  private static int compareDateDescending(XMLGregorianCalendar a, XMLGregorianCalendar b) {
    if (a == null || b == null) {
      return a == b ? 0 : (a == null ? 1 : -1);
    }
    return Xml.compareDateTime(b, a);
  }

  private static XMLGregorianCalendar sourceDateTime(List<Source> sources) {
    List<XMLGregorianCalendar> dates = new ArrayList<>();
    for (Source s : sources) {
      dates.add(Xml.dateTime(s.dateTime()));
    }
    return Xml.maxDateTime(dates);
  }

  private static double lengthWeight(Element spec) {
    if (spec == null) {
      return 0d;
    }
    for (Element length : Xml.children(spec, null, "length")) {
      String w = Xml.attr(length, "weight");
      if (w != null) {
        return number(w);
      }
    }
    return 0d;
  }

  /**
   * The weight configured for a source, from source-weights/source[@name]/@weight or the
   * source-weights/source/(name, weight) element form.
   */
  private static double firstSourceWeight(Element spec, Source source, double fallback) {
    if (spec == null) {
      return fallback;
    }
    List<Element> sources = new ArrayList<>();
    for (Element sw : Xml.children(spec, null, "source-weights")) {
      sources.addAll(Xml.children(sw, null, "source"));
    }
    for (Element s : sources) {
      String name = Xml.attr(s, "name");
      if (name != null && name.equals(source.name()) && s.hasAttribute("weight")) {
        return number(s.getAttribute("weight"));
      }
    }
    for (Element s : sources) {
      for (Element name : Xml.children(s, null, "name")) {
        if (Xml.string(name).equals(source.name())) {
          Element weight = Xml.child(s, null, "weight");
          if (weight != null) {
            return number(Xml.string(weight));
          }
        }
      }
    }
    return fallback;
  }

  private static double number(String s) {
    try {
      return Double.parseDouble(s.trim());
    } catch (NumberFormatException e) {
      return Double.NaN;
    }
  }

  private static int intAttr(Element spec, String name, int fallback) {
    String v = Xml.attr(spec, name);
    if (v == null) {
      return fallback;
    }
    return (int) Math.round(number(v));
  }

  /** fn:string-length(fn:string-join($values/descendant-or-self::text(), " ")). */
  private static int joinedTextLength(List<Node> values) {
    StringBuilder sb = new StringBuilder();
    boolean first = true;
    for (Node v : values) {
      for (Node t : Xml.textNodes(v)) {
        if (!first) {
          sb.append(' ');
        }
        sb.append(t.getNodeValue());
        first = false;
      }
    }
    return sb.codePointCount(0, sb.length());
  }

  // ---- condensing ----

  /** merging:standard-condense-properties. */
  static List<PropertyDef> condense(List<PropertyDef> allProperties) {
    Set<Node> roots = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    for (PropertyDef p : allProperties) {
      for (Node v : p.values()) {
        roots.add(Xml.root(v));
      }
    }
    if (roots.size() == 1) {
      return allProperties;
    }
    return mergeComplementing(new ArrayList<>(allProperties), new ArrayList<>());
  }

  /**
   * merging:merge-complementing-properties. Walks the values in order; every later value that equals
   * the current one, or only adds to it, is folded into it and its sources are added.
   */
  private static List<PropertyDef> mergeComplementing(List<PropertyDef> remaining, List<PropertyDef> merged) {
    while (true) {
      if (remaining.isEmpty()) {
        return merged;
      }
      if (merged.isEmpty() && remaining.size() == 1) {
        return remaining;
      }
      PropertyDef current = remaining.get(0);
      List<Node> currentValues = current.values();
      boolean propHasValues = anyHasValues(currentValues);
      Map<String, List<Node>> currentByType = groupByType(currentValues);
      List<PropertyDef> following = remaining.subList(1, remaining.size());
      boolean isNested = !currentValues.isEmpty()
          && Xml.children(currentValues.get(0)).size() == 1
          && !grandchildren(currentValues).isEmpty();

      List<PropertyDef> complementing = new ArrayList<>();
      List<PropertyDef> rest = new ArrayList<>();
      for (PropertyDef prop : following) {
        if (complements(currentValues, propHasValues, currentByType, isNested, prop.values())) {
          complementing.add(prop);
        } else {
          rest.add(prop);
        }
      }

      if (complementing.isEmpty()) {
        merged.add(current);
      } else {
        merged.add(combine(current, complementing, isNested));
      }
      remaining = rest;
    }
  }

  private static boolean complements(List<Node> currentValues, boolean propHasValues,
      Map<String, List<Node>> currentByType, boolean isNested, List<Node> propValues) {
    if (multiNodeEquals(currentValues, propValues)) {
      return true;
    }
    if (!anyHasValues(propValues) || !propHasValues) {
      return false;
    }
    List<Element> subValues = isNested ? grandchildren(propValues) : childElements(propValues);
    if (subValues.isEmpty()) {
      return groupedNodesComplementary(currentByType, groupByType(propValues));
    }
    StringBuilder all = new StringBuilder();
    for (Node v : propValues) {
      all.append(Xml.string(v));
    }
    if (all.length() == 0) {
      return false;
    }
    // Children and grandchildren of the current value: $current-property-values/(.|*)/*
    List<Element> counterparts = new ArrayList<>(childElements(currentValues));
    counterparts.addAll(grandchildren(currentValues));
    for (Element sub : subValues) {
      QName qn = Xml.qname(sub);
      for (Element counterpart : counterparts) {
        if (!Xml.sameName(Xml.qname(counterpart), qn)) {
          continue;
        }
        if (!(Xml.deepEqual(counterpart, sub) || Xml.string(sub).isEmpty())) {
          return false;
        }
      }
    }
    return true;
  }

  private static PropertyDef combine(PropertyDef current, List<PropertyDef> complementing, boolean isNested) {
    List<Node> currentValues = current.values();
    List<Node> allValues = new ArrayList<>(currentValues);
    for (PropertyDef p : complementing) {
      allValues.addAll(p.values());
    }
    List<Element> pool = Xml.inDocumentOrder(isNested ? grandchildren(allValues) : childElements(allValues));
    Map<String, QName> distinctNames = new LinkedHashMap<>();
    for (Element e : pool) {
      distinctNames.putIfAbsent(Xml.clark(Xml.qname(e)), Xml.qname(e));
    }

    List<Source> sources = new ArrayList<>();
    Set<Source> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    for (Source s : current.sources()) {
      if (seen.add(s)) {
        sources.add(s);
      }
    }
    for (PropertyDef p : complementing) {
      for (Source s : p.sources()) {
        if (seen.add(s)) {
          sources.add(s);
        }
      }
    }

    PropertyDef result = current.copy().withSources(sources);
    boolean allElements = !currentValues.isEmpty();
    for (Node v : currentValues) {
      allElements &= v instanceof Element;
    }
    if (!allElements) {
      // Only element values occur in XML envelopes; other node kinds keep the current value.
      return result;
    }

    Element merged = Xml.element(current.name());
    if (childElements(currentValues).isEmpty()) {
      List<String> texts = new ArrayList<>();
      for (Node v : currentValues) {
        for (Node c = v.getFirstChild(); c != null; c = c.getNextSibling()) {
          if (Xml.isText(c)) {
            texts.add(c.getNodeValue());
          }
        }
      }
      String text = String.join(" ", texts);
      if (!text.isEmpty()) {
        merged.appendChild(merged.getOwnerDocument().createTextNode(text));
      }
    } else {
      // First non-blank occurrence of each sub-property across the complementing values.
      List<Element> candidates = new ArrayList<>(childElements(allValues));
      candidates.addAll(grandchildren(allValues));
      candidates = Xml.inDocumentOrder(candidates);
      List<Element> selectedItems = new ArrayList<>();
      for (QName name : distinctNames.values()) {
        for (Element c : candidates) {
          if (Xml.sameName(Xml.qname(c), name) && !Xml.normalizeSpace(Xml.string(c)).isEmpty()) {
            selectedItems.add(c);
            break;
          }
        }
      }
      Element target = merged;
      if (isNested) {
        Element wrapper = Xml.children(currentValues.get(0)).get(0);
        target = Xml.createElement(merged.getOwnerDocument(), Xml.qname(wrapper));
        merged.appendChild(target);
      }
      for (Element item : selectedItems) {
        Xml.append(target, item);
      }
    }
    return result.withValues(List.of(merged));
  }

  /** merge-impl:multi-node-equals. */
  public static boolean multiNodeEquals(List<Node> a, List<Node> b) {
    if (a.size() != b.size()) {
      return false;
    }
    for (int i = 0; i < a.size(); i++) {
      if (!Xml.deepEqual(a.get(i), b.get(i))) {
        return false;
      }
    }
    return true;
  }

  /** merging:node-has-values applied to each node; true when any has non-blank content. */
  private static boolean anyHasValues(List<Node> nodes) {
    for (Node n : nodes) {
      if (!Xml.normalizeSpace(Xml.string(n)).isEmpty()) {
        return true;
      }
    }
    return false;
  }

  /** merging:group-properties-by-type (xdmp:node-kind). */
  private static Map<String, List<Node>> groupByType(List<Node> nodes) {
    Map<String, List<Node>> map = new LinkedHashMap<>();
    for (Node n : nodes) {
      String kind = n instanceof Element ? "element" : Xml.isText(n) ? "text" : n.getNodeType() == Node.ATTRIBUTE_NODE ? "attribute" : "node";
      map.computeIfAbsent(kind, k -> new ArrayList<>()).add(n);
    }
    return map;
  }

  /** merging:are-grouped-nodes-complementary. */
  private static boolean groupedNodesComplementary(Map<String, List<Node>> g1, Map<String, List<Node>> g2) {
    boolean shared = false;
    for (String k : g1.keySet()) {
      shared |= g2.containsKey(k);
    }
    if (!shared) {
      return false;
    }
    Set<String> kinds = new LinkedHashSet<>(g1.keySet());
    kinds.addAll(g2.keySet());
    for (String kind : kinds) {
      List<Node> n1 = g1.getOrDefault(kind, List.of());
      List<Node> n2 = g2.getOrDefault(kind, List.of());
      boolean firstIsMin = n1.size() < n2.size();
      List<Node> min = firstIsMin ? n1 : n2;
      List<Node> max = firstIsMin ? n2 : n1;
      for (Node n : min) {
        boolean found = false;
        for (Node m : max) {
          if (Xml.string(n).equals(Xml.string(m))) {
            found = true;
            break;
          }
        }
        if (!found) {
          return false;
        }
      }
    }
    return true;
  }

  private static List<Element> childElements(List<Node> nodes) {
    List<Element> out = new ArrayList<>();
    for (Node n : nodes) {
      out.addAll(Xml.children(n));
    }
    return out;
  }

  private static List<Element> grandchildren(List<Node> nodes) {
    List<Element> out = new ArrayList<>();
    for (Element c : childElements(nodes)) {
      out.addAll(Xml.children(c));
    }
    return out;
  }
}
