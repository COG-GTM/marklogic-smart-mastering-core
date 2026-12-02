package io.smartmastering.merging.merge;

import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Port of survivorship/merging/collections.xqy (default-collection-handler) and impl/collections.xqy:
 * which collections a document belongs to after it is merged or archived.
 */
public final class CollectionsHandler {
  private CollectionsHandler() {}

  /** collection-impl:on-merge with the default handler. */
  public static List<String> onMerge(Map<String, ? extends Collection<String>> collectionsByUri, Element eventOptions) {
    return handle(Ns.ON_MERGE_EVENT, collectionsByUri, eventOptions);
  }

  /** collection-impl:on-archive with the default handler. */
  public static List<String> onArchive(Map<String, ? extends Collection<String>> collectionsByUri, Element eventOptions) {
    return handle(Ns.ON_ARCHIVE_EVENT, collectionsByUri, eventOptions);
  }

  /** The merging:algorithms/merging:collections/merging:{event} element of the options, or null. */
  public static Element eventOptions(Element options, String event) {
    if (options == null) {
      return null;
    }
    for (Element algorithms : Xml.children(options, Ns.MERGING, "algorithms")) {
      for (Element collections : Xml.children(algorithms, Ns.MERGING, "collections")) {
        Element e = Xml.child(collections, Ns.MERGING, event);
        if (e != null) {
          return e;
        }
      }
    }
    return null;
  }

  /** collection-impl:default-collection-handler. */
  private static List<String> handle(String event, Map<String, ? extends Collection<String>> collectionsByUri,
      Element eventOptions) {
    List<String> explicit = collectionNames(eventOptions, "set");
    explicit.removeIf(String::isEmpty);
    if (!explicit.isEmpty()) {
      return explicit;
    }
    // The options root is reached through the event element; without one the defaults apply.
    Element mergeOptions = null;
    if (eventOptions != null) {
      Node root = Xml.root(eventOptions);
      Element top = root instanceof org.w3c.dom.Document d ? d.getDocumentElement() : (Element) root;
      if (top != null && Ns.MERGING.equals(top.getNamespaceURI()) && top.getLocalName().equals("options")) {
        mergeOptions = top;
      }
    }

    Set<String> all = new LinkedHashSet<>();
    for (Collection<String> colls : collectionsByUri.values()) {
      all.addAll(colls);
    }
    Set<String> remove = new LinkedHashSet<>(collectionNames(eventOptions, "remove"));
    if (event.equals(Ns.ON_MERGE_EVENT)) {
      all.addAll(configured(mergeOptions, "merged", Ns.MERGED_COLL));
      all.addAll(configured(mergeOptions, "content", Ns.CONTENT_COLL));
    } else if (event.equals(Ns.ON_ARCHIVE_EVENT)) {
      all.addAll(configured(mergeOptions, "archived", Ns.ARCHIVED_COLL));
      remove.addAll(configured(mergeOptions, "content", Ns.CONTENT_COLL));
    }

    List<String> out = new ArrayList<>();
    for (String c : all) {
      if (!remove.contains(c)) {
        out.add(c);
      }
    }
    out.addAll(collectionNames(eventOptions, "add"));
    out.removeIf(c -> Xml.normalizeSpace(c).isEmpty());
    return out;
  }

  private static List<String> collectionNames(Element eventOptions, String action) {
    List<String> out = new ArrayList<>();
    if (eventOptions == null) {
      return out;
    }
    for (Element a : Xml.children(eventOptions, Ns.MERGING, action)) {
      for (Element c : Xml.children(a, Ns.MERGING, "collection")) {
        out.add(Xml.string(c));
      }
    }
    return out;
  }

  /** coll:get-collections over $options/*:collections/*:{kind}. */
  private static List<String> configured(Element options, String kind, String fallback) {
    List<Element> spec = new ArrayList<>();
    if (options != null) {
      for (Element collections : Xml.children(options, null, "collections")) {
        spec.addAll(Xml.children(collections, null, kind));
      }
    }
    List<String> names = new ArrayList<>();
    boolean none = false;
    for (Element e : spec) {
      none |= e.hasAttribute("none");
      if (!Xml.string(e).isEmpty()) {
        names.add(Xml.string(e));
      }
    }
    if (none) {
      return List.of();
    }
    return names.isEmpty() ? List.of(fallback) : names;
  }
}
