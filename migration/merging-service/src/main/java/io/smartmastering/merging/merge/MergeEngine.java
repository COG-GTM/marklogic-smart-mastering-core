package io.smartmastering.merging.merge;

import io.smartmastering.merging.auditing.AuditTrace;
import io.smartmastering.merging.model.AlgorithmInfo;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.PropertyDef;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.store.DocumentStore;
import io.smartmastering.merging.store.TripleStore;
import io.smartmastering.merging.survivorship.AlgorithmRegistry;
import io.smartmastering.merging.survivorship.MergeAlgorithm;
import io.smartmastering.merging.survivorship.StandardAlgorithm;
import io.smartmastering.merging.survivorship.TripleMergeAlgorithm;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.datatype.XMLGregorianCalendar;
import javax.xml.namespace.QName;
import org.springframework.stereotype.Component;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Port of the read-only half of survivorship/merging/base.xqy: given source documents and merge options,
 * work out the surviving properties, headers and triples and build the merged envelope and its audit
 * record. Nothing here writes to the database.
 */
@Component
public class MergeEngine {
  private static final Pattern INSTANCE_PATH = Pattern.compile("^/[\\w\\-]*:?envelope/[\\w\\-]*:?instance");
  private static final Pattern HEADER_PATH = Pattern.compile("^/[\\w]*:?envelope/[\\w]*:?headers");
  private static final Pattern TOP_PATH = Pattern.compile("/\\w*:?envelope/\\w*:?instance/[^/]+/");
  private static final Set<String> SM_HEADER_NAMES = Set.of("id", "merges", "sources");

  private final DocumentStore documents;
  private final TripleStore triples;
  private final AlgorithmRegistry registry;

  public MergeEngine(DocumentStore documents, TripleStore triples, AlgorithmRegistry registry) {
    this.documents = documents;
    this.triples = triples;
    this.registry = registry;
  }

  /** The map returned by merge-impl:parse-final-properties-for-merge. */
  public record Parsed(List<StoredDocument> documents, List<Element> instances, List<Source> sources,
      List<QName> wrapperQNames, List<PropertyDef> finalProperties, Map<String, String> headersNsMap,
      List<FinalHeader> finalHeaders, List<Triple> finalTriples) {}

  /** A merged header: its path and the surviving values. */
  public record FinalHeader(String path, List<Node> values) {}

  /** The map returned by merge-impl:build-merge-models-by-uri: "uri", "value" and "audit-trace". */
  public record MergeModel(String uri, Element value, AuditTrace.Built auditTrace) {}

  // ---------------------------------------------------------------------------------------------
  // build-merge-models-by-uri
  // ---------------------------------------------------------------------------------------------

  /** The id used for a preview: the id of an already merged input, or the MD5 of the sorted URIs. */
  public String previewId(List<String> uris) {
    for (String uri : uris) {
      if (uri.startsWith(Ns.MERGED_DIR)) {
        return uri.substring(Ns.MERGED_DIR.length()).replaceAll("\\.(json|xml)", "");
      }
    }
    try {
      String joined = String.join("##", sortedWithDuplicates(uris));
      return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(joined.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> sortedWithDuplicates(List<String> uris) {
    List<String> sorted = new ArrayList<>(uris);
    sorted.sort(null);
    return sorted;
  }

  public MergeModel buildMergeModelsByUri(RequestContext ctx, List<String> uris, MergeOptions options, String id) {
    Set<String> expanded = new LinkedHashSet<>();
    for (String uri : uris) {
      if (uri.startsWith(Ns.MERGED_DIR)) {
        StoredDocument merged = documents.get(uri);
        if (merged != null) {
          for (Element e : Xml.path(merged.content(), null, "envelope", "headers", "merges", "document-uri")) {
            expanded.add(Xml.string(e));
          }
        }
      } else {
        expanded.add(uri);
      }
    }
    Parsed parsed = parseFinalPropertiesForMerge(new ArrayList<>(expanded), options);
    if (parsed.documents().isEmpty()) {
      throw new IllegalArgumentException("None of the documents to merge exist: " + String.join(", ", uris));
    }
    String mergeUri = Ns.MERGED_DIR + id + ".xml";
    AuditTrace.Built audit = AuditTrace.build(ctx, Ns.MERGE_ACTION, uris, mergeUri,
        AuditTrace.attachments(mergeUri, parsed.finalProperties()));
    Element value = buildEnvelope(ctx, id, uris, parsed, options);
    return new MergeModel(mergeUri, value, audit);
  }

  /** merge-impl:parse-final-properties-for-merge. */
  public Parsed parseFinalPropertiesForMerge(List<String> uris, MergeOptions options) {
    List<StoredDocument> docs = new ArrayList<>();
    for (String uri : uris) {
      StoredDocument d = documents.get(uri);
      if (d != null) {
        docs.add(d);
      }
    }
    List<Element> instances = getInstances(docs);
    List<QName> wrappers = new ArrayList<>();
    if (!docs.isEmpty()) {
      Document first = docs.get(0).content();
      Element instanceRoot = instanceRoot(first);
      for (Element instance : instances) {
        if (Xml.root(instance) != first) {
          continue;
        }
        // Names from the instance up to, but not including, es:instance; innermost first.
        for (Node n = instance; n instanceof Element e && n != instanceRoot; n = n.getParentNode()) {
          wrappers.add(Xml.qname(e));
        }
        break;
      }
    }
    List<Source> sources = getSources(docs, options);
    List<PropertyDef> finalProperties = buildFinalProperties(options, instances, docs, sources);
    Map<String, String> headersNsMap = new LinkedHashMap<>();
    List<FinalHeader> finalHeaders = buildFinalHeaders(options, docs, sources, headersNsMap);
    List<Triple> finalTriples = buildFinalTriples(options, docs, sources);
    return new Parsed(docs, instances, sources, wrappers, finalProperties, headersNsMap, finalHeaders, finalTriples);
  }

  private static Element instanceRoot(Document doc) {
    List<Element> roots = Xml.path(doc, Ns.ES, "envelope", "instance");
    return roots.isEmpty() ? null : roots.get(0);
  }

  /** merge-impl:get-instances: the element of each document that holds the entity's properties. */
  public List<Element> getInstances(List<StoredDocument> docs) {
    List<Element> out = new ArrayList<>();
    for (StoredDocument doc : docs) {
      for (Element instanceRoot : Xml.path(doc.content(), Ns.ES, "envelope", "instance")) {
        List<Element> candidates = new ArrayList<>();
        for (Element child : Xml.children(instanceRoot)) {
          boolean isInfo = Ns.ES.equals(child.getNamespaceURI()) && child.getLocalName().equals("info");
          if (!isInfo && !Xml.children(child).isEmpty()) {
            candidates.add(child);
          }
        }
        if (candidates.size() != 1) {
          out.add(instanceRoot);
        } else if (candidates.get(0).getNamespaceURI() == null && candidates.get(0).getLocalName().equals("MDM")) {
          for (Element c : Xml.children(candidates.get(0))) {
            out.addAll(Xml.children(c));
          }
        } else {
          out.add(candidates.get(0));
        }
      }
    }
    return out;
  }

  /**
   * merge-impl:get-sources: one entry per source recorded in a document's headers, newest first by the
   * timestamp found at the configured std-algorithm/timestamp path.
   */
  public List<Source> getSources(List<StoredDocument> docs, MergeOptions options) {
    String tsPath = null;
    Map<String, String> nsMap = Map.of();
    for (Element algorithms : Xml.children(options.root(), Ns.MERGING, "algorithms")) {
      for (Element std : Xml.children(algorithms, Ns.MERGING, "std-algorithm")) {
        if (nsMap.isEmpty()) {
          nsMap = Xml.prefixMap(std);
        }
        for (Element timestamp : Xml.children(std, Ns.MERGING, "timestamp")) {
          if (tsPath == null && timestamp.hasAttribute("path")) {
            tsPath = timestamp.getAttribute("path");
          }
        }
      }
    }

    record Dated(Source source, XMLGregorianCalendar lastUpdated) {}
    List<Dated> dated = new ArrayList<>();
    for (StoredDocument doc : docs) {
      XMLGregorianCalendar lastUpdated = null;
      if (tsPath != null && !tsPath.isEmpty()) {
        for (Node n : Xml.unpath(tsPath, nsMap, doc.content())) {
          lastUpdated = Xml.dateTime(Xml.string(n));
          if (lastUpdated != null) {
            break;
          }
        }
      }
      String dateTime = lastUpdated == null ? "" : lastUpdated.toXMLFormat();
      List<Element> sourceElements = new ArrayList<>();
      for (Element sources : Xml.path(doc.content(), Ns.ES, "envelope", "headers")) {
        for (Element s : Xml.children(sources, null, "sources")) {
          for (Element c : Xml.children(s)) {
            if (c.getLocalName().equals("source") || c.getLocalName().equals("name")) {
              sourceElements.add(c);
            }
          }
        }
      }
      if (sourceElements.isEmpty()) {
        dated.add(new Dated(new Source(doc.uri(), dateTime, doc.uri()), lastUpdated));
      }
      for (Element s : sourceElements) {
        String name;
        if (s.getLocalName().equals("name")) {
          name = Xml.string(s);
        } else {
          List<Element> names = Xml.descendants(s, null, "name");
          name = names.isEmpty() ? "" : Xml.string(names.get(0));
        }
        dated.add(new Dated(new Source(name, dateTime, doc.uri()), lastUpdated));
      }
    }
    dated.sort((a, b) -> {
      if (a.lastUpdated() == null || b.lastUpdated() == null) {
        return a.lastUpdated() == b.lastUpdated() ? 0 : (a.lastUpdated() == null ? 1 : -1);
      }
      return Xml.compareDateTime(b.lastUpdated(), a.lastUpdated());
    });
    List<Source> out = new ArrayList<>();
    for (Dated d : dated) {
      out.add(d.source());
    }
    return out;
  }

  // ---------------------------------------------------------------------------------------------
  // merge specs
  // ---------------------------------------------------------------------------------------------

  private static List<Element> propertyDefs(Element options) {
    List<Element> out = new ArrayList<>();
    for (Element defs : Xml.children(options, Ns.MERGING, "property-defs")) {
      out.addAll(Xml.children(defs, Ns.MERGING, "property"));
    }
    return out;
  }

  private static List<Element> merges(Element options, String local) {
    List<Element> out = new ArrayList<>();
    for (Element merging : Xml.children(options, Ns.MERGING, "merging")) {
      out.addAll(Xml.children(merging, Ns.MERGING, local));
    }
    return out;
  }

  private static Element mergeForNames(Element options, Set<String> names) {
    for (Element merge : merges(options, "merge")) {
      if (merge.hasAttribute("property-name") && names.contains(merge.getAttribute("property-name"))) {
        return merge;
      }
    }
    return null;
  }

  /** merge-impl:get-merge-spec: the merge rule for a property identified by namespace and local name. */
  public Element getMergeSpec(Element options, QName prop) {
    Set<String> names = new LinkedHashSet<>();
    for (Element p : propertyDefs(options)) {
      if (p.hasAttribute("namespace") && p.hasAttribute("localname")
          && p.getAttribute("namespace").equals(prop.getNamespaceURI())
          && p.getAttribute("localname").equals(prop.getLocalPart()) && p.hasAttribute("name")) {
        names.add(p.getAttribute("name"));
      }
    }
    return expandMergeSpec(options, mergeForNames(options, names));
  }

  /** merge-impl:get-path-merge-spec: the merge rule for a property identified by path. */
  public Element getPathMergeSpec(Element options, String path) {
    Set<String> names = new LinkedHashSet<>();
    for (Element p : propertyDefs(options)) {
      if (p.hasAttribute("path") && p.getAttribute("path").equals(path) && p.hasAttribute("name")) {
        names.add(p.getAttribute("name"));
      }
    }
    return expandMergeSpec(options, mergeForNames(options, names));
  }

  /**
   * merge-impl:expand-merge-spec: fall back to the default merge rule when a property has none, and pull
   * in the attributes and children of a referenced merge-strategy (the rule's own settings win).
   */
  public Element expandMergeSpec(Element options, Element mergeDetails) {
    Element details = mergeDetails;
    if (details == null) {
      for (Element merge : merges(options, "merge")) {
        if (merge.hasAttribute("default") && isTrue(merge.getAttribute("default"))) {
          details = merge;
          break;
        }
      }
    }
    if (details == null || !details.hasAttribute("strategy")) {
      return details;
    }
    Element strategy = null;
    for (Element s : merges(options, "merge-strategy")) {
      if (details.getAttribute("strategy").equals(s.getAttribute("name"))) {
        strategy = s;
        break;
      }
    }
    Element expanded = Xml.element(Ns.MERGING, "merge");
    List<Element> order = new ArrayList<>();
    if (strategy != null) {
      order.add(strategy);
    }
    order.add(details);
    // Strategy attributes first, then the rule's own attributes on top.
    for (Element from : order) {
      for (Attr a : Xml.attributes(from)) {
        expanded.setAttributeNS(a.getNamespaceURI(), a.getName(), a.getValue());
      }
    }
    Set<String> seen = new LinkedHashSet<>();
    List<Element> pool = new ArrayList<>(Xml.children(details));
    if (strategy != null) {
      pool.addAll(Xml.children(strategy));
    }
    for (Element child : pool) {
      if (seen.add(Xml.clark(Xml.qname(child)))) {
        Xml.append(expanded, child);
      }
    }
    return expanded;
  }

  private static boolean isTrue(String s) {
    String v = s.trim();
    return v.equals("true") || v.equals("1");
  }

  /** merge-impl:build-merging-map: algorithm name to function. */
  private Map<String, MergeAlgorithm> algorithmsMap(Element options) {
    Map<String, MergeAlgorithm> map = new LinkedHashMap<>();
    for (Element a : Xml.descendants(options, null, "algorithm")) {
      MergeAlgorithm algorithm = registry.lookup(a.getAttribute("function"), a.getAttribute("namespace"), a.getAttribute("at"));
      if (algorithm != null) {
        map.put(a.getAttribute("name"), algorithm);
      }
    }
    return map;
  }

  private static String optionsReference(MergeOptions options) {
    if (options.uri() != null) {
      return options.uri();
    }
    // The XQuery records base64(xdmp:describe($options)); the serialized options stand in for that.
    return Base64.getEncoder().encodeToString(Xml.serialize(options.root()).getBytes(StandardCharsets.UTF_8));
  }

  private List<PropertyDef> runAlgorithm(MergeAlgorithm algorithm, QName name, List<PropertyDef> wrapped, Element spec) {
    if (algorithm != null) {
      return algorithm.merge(name, wrapped, spec);
    }
    return StandardAlgorithm.standard(name, wrapped, spec);
  }

  // ---------------------------------------------------------------------------------------------
  // build-final-properties
  // ---------------------------------------------------------------------------------------------

  /**
   * merge-impl:build-final-properties: the surviving value(s) of every instance property, first the
   * properties configured by path, then each top-level property.
   */
  public List<PropertyDef> buildFinalProperties(MergeOptions mergeOptions, List<Element> instances,
      List<StoredDocument> docs, List<Source> sources) {
    Element options = mergeOptions.root();
    // map:new over one entry per source: a later source of the same document replaces an earlier one.
    Map<String, Source> sourcesByDocumentUri = new LinkedHashMap<>();
    for (Source s : sources) {
      sourcesByDocumentUri.put(s.documentUri(), s);
    }

    List<Element> instanceChildren = new ArrayList<>();
    for (Element instance : instances) {
      instanceChildren.addAll(Xml.children(instance));
    }
    instanceChildren = Xml.inDocumentOrder(instanceChildren);
    Map<String, QName> topLevel = new LinkedHashMap<>();
    for (Element e : instanceChildren) {
      topLevel.putIfAbsent(Xml.clark(Xml.qname(e)), Xml.qname(e));
    }

    Map<String, String> nsMap = new LinkedHashMap<>();
    for (Element defs : Xml.children(options, Ns.MERGING, "property-defs")) {
      boolean hasLocalname = false;
      for (Element p : Xml.children(defs, Ns.MERGING, "property")) {
        hasLocalname |= p.hasAttribute("localname");
      }
      if (hasLocalname) {
        nsMap.putAll(Xml.prefixMap(defs));
      }
    }

    Map<String, MergeAlgorithm> algorithms = algorithmsMap(options);
    String optionsRef = optionsReference(mergeOptions);
    List<PropertyDef> out = new ArrayList<>();

    for (Element pathProp : propertyDefs(options)) {
      if (!pathProp.hasAttribute("path") || !INSTANCE_PATH.matcher(pathProp.getAttribute("path")).find()) {
        continue;
      }
      String path = pathProp.getAttribute("path");
      Element spec = getPathMergeSpec(options, path);
      String algorithmName = spec == null ? "" : spec.getAttribute("algorithm-ref");
      MergeAlgorithm algorithm = algorithms.get(algorithmName);
      AlgorithmInfo info = new AlgorithmInfo(algorithm != null ? algorithmName : "standard", optionsRef);

      // merge-impl:get-instance-props-by-path
      String instPath = stripTopPath(path);
      String[] parts = instPath.split("/");
      String targetStr = parts[parts.length - 1];
      StringBuilder middle = new StringBuilder();
      for (int i = 0; i < parts.length - 1; i++) {
        if (middle.length() > 0) {
          middle.append('/');
        }
        middle.append(parts[i]);
      }
      QName target = Xml.resolve(targetStr, nsMap);
      List<Element> instanceProps = new ArrayList<>();
      for (Element instance : instances) {
        List<Node> parents = middle.length() == 0 ? List.of(instance) : Xml.unpath(middle.toString(), nsMap, instance);
        for (Node parent : parents) {
          for (Element child : Xml.children(parent)) {
            if (Xml.sameName(Xml.qname(child), target)) {
              instanceProps.add(child);
            }
          }
        }
      }
      List<PropertyDef> wrapped = new ArrayList<>();
      for (StoredDocument doc : docs) {
        for (Element value : instanceProps) {
          if (Xml.root(value) == doc.content()) {
            wrapped.add(new PropertyDef(target, value, sourcesFor(sourcesByDocumentUri, doc.uri()))
                .withPath(path, nsMap).withAlgorithm(info));
          }
        }
      }
      out.addAll(runAlgorithm(algorithm, target, wrapped, spec));
    }

    for (QName prop : topLevel.values()) {
      List<Element> instanceProps = new ArrayList<>();
      for (Element e : instanceChildren) {
        if (Xml.sameName(Xml.qname(e), prop)) {
          instanceProps.add(e);
        }
      }
      Element spec = getMergeSpec(options, prop);
      String algorithmName = spec == null ? "" : spec.getAttribute("algorithm-ref");
      MergeAlgorithm algorithm = algorithms.get(algorithmName);
      AlgorithmInfo info = new AlgorithmInfo(algorithm != null ? algorithmName : "standard", optionsRef);
      List<PropertyDef> wrapped = new ArrayList<>();
      for (StoredDocument doc : docs) {
        for (Element value : instanceProps) {
          if (Xml.root(value) == doc.content()) {
            wrapped.add(new PropertyDef(prop, value, sourcesFor(sourcesByDocumentUri, doc.uri()))
                .withAlgorithm(info).withRetainArray(false));
          }
        }
      }
      out.addAll(runAlgorithm(algorithm, prop, wrapped, spec));
    }
    return out;
  }

  private static List<Source> sourcesFor(Map<String, Source> byUri, String uri) {
    Source s = byUri.get(uri);
    return s == null ? List.of() : List.of(s);
  }

  /** merge-impl:strip-top-path: drop /envelope/instance/{top property}/ from a path. */
  public static String stripTopPath(String path) {
    return TOP_PATH.matcher(path).replaceFirst("");
  }

  // ---------------------------------------------------------------------------------------------
  // build-final-headers / build-final-triples
  // ---------------------------------------------------------------------------------------------

  /**
   * merge-impl:build-final-headers. Top-level headers that no path property covers go through the same
   * survivorship rule as instance properties; headers configured by path are merged per path.
   *
   * @param nsMapOut receives the prefix bindings of merging:property-defs
   */
  public List<FinalHeader> buildFinalHeaders(MergeOptions mergeOptions, List<StoredDocument> docs,
      List<Source> sources, Map<String, String> nsMapOut) {
    Element options = mergeOptions.root();
    List<Element> headerPathDefs = new ArrayList<>();
    for (Element p : propertyDefs(options)) {
      if (p.hasAttribute("path") && HEADER_PATH.matcher(p.getAttribute("path")).find()) {
        headerPathDefs.add(p);
      }
    }
    Map<String, MergeAlgorithm> algorithms = algorithmsMap(options);
    for (Element defs : Xml.children(options, Ns.MERGING, "property-defs")) {
      nsMapOut.putAll(Xml.prefixMap(defs));
    }

    List<Element> headerChildren = new ArrayList<>();
    for (StoredDocument doc : docs) {
      for (Element headers : Xml.path(doc.content(), null, "envelope", "headers")) {
        for (Element child : Xml.children(headers)) {
          if (!SM_HEADER_NAMES.contains(child.getLocalName())) {
            headerChildren.add(child);
          }
        }
      }
    }
    headerChildren = Xml.inDocumentOrder(headerChildren);
    Map<String, QName> topLevel = new LinkedHashMap<>();
    for (Element e : headerChildren) {
      topLevel.putIfAbsent(Xml.clark(Xml.qname(e)), Xml.qname(e));
    }

    List<FinalHeader> out = new ArrayList<>();
    for (QName top : topLevel.values()) {
      String local = top.getLocalPart();
      Pattern pathRegex = Pattern.compile("^/[\\w]*:?envelope/[\\w]*:?headers/[\\w]*:?" + local);
      boolean coveredByPath = false;
      for (Element p : headerPathDefs) {
        coveredByPath |= pathRegex.matcher(p.getAttribute("path")).find();
      }
      if (coveredByPath) {
        continue;
      }
      Element spec = getMergeSpec(options, top);
      MergeAlgorithm algorithm = algorithms.get(spec == null ? "" : spec.getAttribute("algorithm-ref"));
      List<PropertyDef> raw = new ArrayList<>();
      for (Element value : headerChildren) {
        if (Xml.sameName(Xml.qname(value), top)) {
          raw.add(new PropertyDef(top, value, sourcesOfDocument(sources, docs, value)));
        }
      }
      if (!raw.isEmpty()) {
        out.add(new FinalHeader("/es:envelope/es:headers/" + local, flatten(runAlgorithm(algorithm, top, raw, spec))));
      }
    }

    for (Element property : headerPathDefs) {
      String path = property.getAttribute("path");
      Element spec = getPathMergeSpec(options, path);
      MergeAlgorithm algorithm = algorithms.get(spec == null ? "" : spec.getAttribute("algorithm-ref"));
      List<PropertyDef> raw = getRawValues(docs, property, sources, nsMapOut);
      if (!raw.isEmpty()) {
        out.add(new FinalHeader(path, flatten(runAlgorithm(algorithm, raw.get(0).name(), raw, spec))));
      }
    }
    return out;
  }

  private static List<Node> flatten(List<PropertyDef> props) {
    List<Node> out = new ArrayList<>();
    for (PropertyDef p : props) {
      out.addAll(p.values());
    }
    return out;
  }

  private static List<Source> sourcesOfDocument(List<Source> sources, List<StoredDocument> docs, Node node) {
    Node root = Xml.root(node);
    List<Source> out = new ArrayList<>();
    for (StoredDocument doc : docs) {
      if (doc.content() == root) {
        for (Source s : sources) {
          if (doc.uri().equals(s.documentUri())) {
            out.add(s);
          }
        }
      }
    }
    return out;
  }

  /** merge-impl:get-raw-values: every value found at a configured path, with the sources of its document. */
  public List<PropertyDef> getRawValues(List<StoredDocument> docs, Element property, List<Source> sources,
      Map<String, String> nsMap) {
    String path = property.getAttribute("path");
    String tail = path.replaceAll("(.*/)", "");
    QName name = tail.contains(":") ? Xml.resolve(tail, Xml.prefixMap(property)) : new QName("", tail, "");
    List<PropertyDef> out = new ArrayList<>();
    for (StoredDocument doc : docs) {
      List<Source> docSources = new ArrayList<>();
      for (Source s : sources) {
        if (doc.uri().equals(s.documentUri())) {
          docSources.add(s);
        }
      }
      for (Node value : Xml.unpath(path, nsMap, doc.content())) {
        out.add(new PropertyDef(name, value, docSources));
      }
    }
    return out;
  }

  /**
   * merge-impl:build-final-triples: the configured triple-merge function, or by default every distinct
   * triple of the source documents.
   */
  public List<Triple> buildFinalTriples(MergeOptions mergeOptions, List<StoredDocument> docs, List<Source> sources) {
    Element tripleMerge = Xml.child(mergeOptions.root(), Ns.MERGING, "triple-merge");
    String function = tripleMerge != null && tripleMerge.hasAttribute("function") ? tripleMerge.getAttribute("function") : "standard-triples";
    String namespace = tripleMerge == null ? "" : tripleMerge.getAttribute("namespace");
    String at = tripleMerge == null ? "" : tripleMerge.getAttribute("at");
    TripleMergeAlgorithm algorithm = registry.lookupTriples(function, namespace, at);
    if (algorithm != null) {
      return algorithm.merge(mergeOptions, docs, sources, tripleMerge);
    }
    List<String> uris = new ArrayList<>();
    for (StoredDocument d : docs) {
      uris.add(d.uri());
    }
    return triples.distinctDocumentTriples(uris);
  }

  // ---------------------------------------------------------------------------------------------
  // building the merged envelope
  // ---------------------------------------------------------------------------------------------

  /** merge-impl:build-merge-models-by-final-properties-to-xml. */
  private Element buildEnvelope(RequestContext ctx, String id, List<String> uris, Parsed parsed, MergeOptions options) {
    Element envelope = Xml.element(Ns.ES, "es:envelope");
    envelope.setAttributeNS(Ns.XMLNS, "xmlns:sm", Ns.SM);
    buildHeaders(ctx, envelope, id, parsed.documents(), uris, parsed.finalHeaders(), parsed.headersNsMap(), options);

    Element triplesElement = Xml.add(envelope, Ns.ES, "es:triples");
    for (Triple t : parsed.finalTriples()) {
      TripleStore.toElement(triplesElement, t);
    }

    Element instance = Xml.add(envelope, Ns.ES, "es:instance");
    Element firstInstanceRoot = instanceRoot(parsed.documents().get(0).content());
    if (firstInstanceRoot != null) {
      for (Element info : Xml.children(firstInstanceRoot, Ns.ES, "info")) {
        Xml.append(instance, info);
      }
    }
    buildInstanceBody(instance, parsed.finalProperties(), parsed.wrapperQNames());
    return envelope;
  }

  /**
   * merge-impl:build-instance-body-by-final-properties (XML): lay the surviving top-level properties
   * under the wrapper elements, then overlay values of properties configured by path.
   */
  public void buildInstanceBody(Element instance, List<PropertyDef> finalProperties, List<QName> wrapperQNames) {
    Document d = instance.getOwnerDocument();
    Element container = instance;
    Element outermost = null;
    // wrapperQNames is innermost first; build outermost first.
    for (int i = wrapperQNames.size() - 1; i >= 0; i--) {
      Element wrapper = Xml.createElement(d, wrapperQNames.get(i));
      container.appendChild(wrapper);
      container = wrapper;
      if (outermost == null) {
        outermost = wrapper;
      }
    }
    List<Element> topElements = new ArrayList<>();
    for (PropertyDef prop : finalProperties) {
      if (prop.path() != null) {
        continue;
      }
      boolean allElements = !prop.values().isEmpty();
      for (Node v : prop.values()) {
        allElements &= v instanceof Element;
      }
      if (allElements) {
        for (Node v : prop.values()) {
          Node copy = Xml.append(container, v);
          if (wrapperQNames.isEmpty()) {
            topElements.add((Element) copy);
          }
        }
      } else {
        Element e = Xml.createElement(d, prop.name());
        container.appendChild(e);
        for (Node v : prop.values()) {
          Xml.append(e, v);
        }
        if (wrapperQNames.isEmpty()) {
          topElements.add(e);
        }
      }
    }
    if (outermost != null) {
      topElements.add(outermost);
    }

    // merge-impl:find-updates / mem:replace
    for (Element top : topElements) {
      for (PropertyDef pathProp : finalProperties) {
        if (pathProp.path() == null) {
          continue;
        }
        String lowerPath = stripTopPath(pathProp.path());
        for (Node target : Xml.unpath(lowerPath, pathProp.nsMap(), top)) {
          Node parent = target.getParentNode();
          if (!(parent instanceof Element parentElement)) {
            continue;
          }
          for (Node v : pathProp.values()) {
            Node copy = Xml.append(parentElement, v);
            parentElement.insertBefore(copy, target);
          }
          parentElement.removeChild(target);
        }
      }
    }
  }

  /** merge-impl:build-headers (XML). */
  private void buildHeaders(RequestContext ctx, Element envelope, String id, List<StoredDocument> docs,
      List<String> uris, List<FinalHeader> finalHeaders, Map<String, String> headersNsMap, MergeOptions options) {
    TreeSet<String> allUris = new TreeSet<>(uris);
    for (StoredDocument doc : docs) {
      allUris.add(doc.uri());
    }
    List<StoredDocument> allMergedDocs = new ArrayList<>();
    for (String uri : allUris) {
      if (uri.startsWith(Ns.MERGED_DIR)) {
        StoredDocument merged = documents.get(uri);
        if (merged != null) {
          allMergedDocs.add(merged);
        }
      }
    }

    List<String> configuredPaths = new ArrayList<>();
    for (FinalHeader h : finalHeaders) {
      configuredPaths.add(relativeHeaderPath(h.path()));
    }
    Set<String> ancestorPaths = configPathsAndAncestors(configuredPaths);

    List<Element> nonSmHeaders = new ArrayList<>();
    List<Element> sourceElements = new ArrayList<>();
    for (StoredDocument doc : docs) {
      for (Element headers : Xml.path(doc.content(), Ns.ES, "envelope", "headers")) {
        for (Element child : Xml.children(headers)) {
          if (!Ns.SM.equals(child.getNamespaceURI())) {
            nonSmHeaders.add(child);
          }
        }
        for (Element sources : Xml.children(headers, Ns.SM, "sources")) {
          sourceElements.addAll(Xml.children(sources, Ns.SM, "source"));
        }
      }
    }
    nonSmHeaders = Xml.inDocumentOrder(nonSmHeaders);
    sourceElements = Xml.inDocumentOrder(sourceElements);

    Map<String, Object> combined = new LinkedHashMap<>();
    prepUnconfigured("", ancestorPaths, configuredPaths, nonSmHeaders, combined);
    for (FinalHeader header : finalHeaders) {
      List<String> parts = new ArrayList<>();
      for (String part : relativeHeaderPath(header.path()).split("/")) {
        if (!part.isEmpty()) {
          parts.add(part);
        }
      }
      addMergedPart(combined, parts, header.values());
    }

    Element headers = Xml.add(envelope, Ns.ES, "es:headers");
    Xml.add(headers, Ns.SM, "sm:id", id);
    Element merges = Xml.add(headers, Ns.SM, "sm:merges");
    for (String uri : allUris) {
      Element documentUri = Xml.add(merges, Ns.SM, "sm:document-uri", uri);
      String lastMerge;
      if (uris.contains(uri)) {
        lastMerge = ctx.now();
      } else {
        List<XMLGregorianCalendar> previous = new ArrayList<>();
        for (StoredDocument merged : allMergedDocs) {
          for (Element e : Xml.path(merged.content(), Ns.ES, "envelope", "headers")) {
            for (Element m : Xml.children(e, Ns.SM, "merges")) {
              for (Element du : Xml.children(m, Ns.SM, "document-uri")) {
                if (Xml.string(du).equals(uri) && du.hasAttribute("last-merge")) {
                  previous.add(Xml.dateTime(du.getAttribute("last-merge")));
                }
              }
            }
          }
        }
        XMLGregorianCalendar max = Xml.maxDateTime(previous);
        lastMerge = max == null ? "" : max.toXMLFormat();
      }
      documentUri.setAttribute("last-merge", lastMerge);
    }
    Element sources = Xml.add(headers, Ns.SM, "sm:sources");
    for (Element source : distinctNodeValues(sourceElements)) {
      Xml.append(sources, source);
    }
    Element mergeOptions = Xml.add(headers, Ns.SM, "sm:merge-options");
    mergeOptions.setAttributeNS(Ns.XML, "xml:lang", "zxx");
    Xml.add(mergeOptions, Ns.SM, "sm:value", options.uri() != null ? options.uri() : zipHex(options.root()));

    mapToXml(headers, headersNsMap, combined);
  }

  /** Removes "/…headers" from the front of a header path. */
  private static String relativeHeaderPath(String path) {
    return path.replaceAll("/.*headers(/.*)", "$1");
  }

  /** merge-impl:distinct-node-values: drop a node when an equal one follows it. */
  public static List<Element> distinctNodeValues(List<Element> nodes) {
    List<Element> out = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++) {
      boolean laterEqual = false;
      for (int j = i + 1; j < nodes.size(); j++) {
        if (Xml.deepEqual(nodes.get(j), nodes.get(i))) {
          laterEqual = true;
          break;
        }
      }
      if (!laterEqual) {
        out.add(nodes.get(i));
      }
    }
    return out;
  }

  /** merge-impl:config-paths-and-ancestors. */
  public static Set<String> configPathsAndAncestors(List<String> paths) {
    Set<String> out = new LinkedHashSet<>();
    for (String path : paths) {
      StringBuilder sb = new StringBuilder();
      for (String part : path.split("/")) {
        if (!part.isEmpty()) {
          sb.append('/').append(part);
          out.add(sb.toString());
        }
      }
    }
    return out;
  }

  /**
   * merge-impl:prep-unconfigured-xml: header elements unrelated to any configured path pass through;
   * elements on a configured path are left out so the merged values can take their place.
   */
  @SuppressWarnings("unchecked")
  public static void prepUnconfigured(String path, Set<String> ancestorPaths, List<String> configuredPaths,
      List<Element> headers, Map<String, Object> m) {
    for (Element current : headers) {
      String currPath = path + "/" + current.getNodeName();
      String key = Xml.clark(Xml.qname(current));
      if (!ancestorPaths.contains(currPath)) {
        appendNode(m, key, current);
      } else if (configuredPaths.contains(currPath)) {
        // replaced by the merged values
      } else {
        List<Element> children = Xml.children(current);
        if (children.isEmpty()) {
          appendNode(m, key, current);
          continue;
        }
        Map<String, Object> childMap = new LinkedHashMap<>();
        prepUnconfigured(currPath, ancestorPaths, configuredPaths, children, childMap);
        if (!childMap.isEmpty()) {
          Object existing = m.get(key);
          if (existing instanceof Map) {
            unionInto((Map<String, Object>) existing, childMap);
          } else {
            m.put(key, childMap);
          }
        }
      }
    }
  }

  @SuppressWarnings("unchecked")
  private static void appendNode(Map<String, Object> m, String key, Node node) {
    Object existing = m.get(key);
    if (existing instanceof List) {
      ((List<Node>) existing).add(node);
    } else {
      List<Node> list = new ArrayList<>();
      list.add(node);
      m.put(key, list);
    }
  }

  /** map:map "+": keys of both; values under a shared key are combined. */
  @SuppressWarnings("unchecked")
  private static void unionInto(Map<String, Object> target, Map<String, Object> other) {
    for (Map.Entry<String, Object> e : other.entrySet()) {
      Object existing = target.get(e.getKey());
      if (existing instanceof Map && e.getValue() instanceof Map) {
        unionInto((Map<String, Object>) existing, (Map<String, Object>) e.getValue());
      } else if (existing instanceof List && e.getValue() instanceof List) {
        ((List<Node>) existing).addAll((List<Node>) e.getValue());
      } else if (existing == null) {
        target.put(e.getKey(), e.getValue());
      }
    }
  }

  /** merge-impl:add-merged-part. */
  @SuppressWarnings("unchecked")
  public static void addMergedPart(Map<String, Object> m, List<String> pathParts, List<Node> values) {
    if (pathParts.isEmpty()) {
      return;
    }
    String key = pathParts.get(0);
    List<String> tail = pathParts.subList(1, pathParts.size());
    if (m.containsKey(key)) {
      if (!tail.isEmpty() && m.get(key) instanceof Map) {
        addMergedPart((Map<String, Object>) m.get(key), tail, values);
      }
    } else if (!tail.isEmpty()) {
      Map<String, Object> childMap = new LinkedHashMap<>();
      addMergedPart(childMap, tail, values);
      m.put(key, childMap);
    } else {
      m.put(key, new ArrayList<>(values));
    }
  }

  /**
   * merge-impl:map-to-xml: turn the nested map of header names into nested elements under parent. A map
   * that has "sources", "values" and "name" is a merged property and contributes its values.
   */
  @SuppressWarnings("unchecked")
  public static void mapToXml(Element parent, Map<String, String> nsMap, Map<String, Object> m) {
    for (Map.Entry<String, Object> e : m.entrySet()) {
      Object value = e.getValue();
      if (value instanceof Map) {
        Map<String, Object> map = (Map<String, Object>) value;
        if (map.containsKey("sources") && map.containsKey("values") && map.containsKey("name")) {
          appendValues(parent, map.get("values"));
        } else {
          Element child = Xml.createElement(parent.getOwnerDocument(), keyToQName(e.getKey(), nsMap));
          parent.appendChild(child);
          mapToXml(child, nsMap, map);
        }
      } else {
        appendValues(parent, value);
      }
    }
  }

  /** Nodes are copied in; source descriptions contribute nothing; atomic values become text. */
  private static void appendValues(Element parent, Object value) {
    if (value instanceof Node n) {
      Xml.append(parent, n);
    } else if (value instanceof List<?> list) {
      for (Object item : list) {
        appendValues(parent, item);
      }
    } else if (value instanceof String s) {
      parent.appendChild(parent.getOwnerDocument().createTextNode(s));
    }
  }

  private static QName keyToQName(String key, Map<String, String> nsMap) {
    if (key.startsWith("{")) {
      int end = key.indexOf('}');
      return new QName(key.substring(1, end), key.substring(end + 1), "");
    }
    return Xml.resolve(key, nsMap);
  }

  // ---------------------------------------------------------------------------------------------
  // options carried inside the merged document
  // ---------------------------------------------------------------------------------------------

  /** fn:string(xdmp:zip-create(<part>merge-options.xml</part>, $options)): the zip as xs:hexBinary. */
  public static String zipHex(Element options) {
    try {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
        zip.putNextEntry(new ZipEntry("merge-options.xml"));
        byte[] xml = Xml.serialize(options).getBytes(StandardCharsets.UTF_8);
        if (xml.length > MAX_OPTIONS_BYTES) {
          // rejected here so that a merge that could not be rolled back is never saved
          throw new IllegalArgumentException("Inline merge options are larger than " + MAX_OPTIONS_BYTES
              + " bytes; save them and pass their name instead");
        }
        zip.write(xml);
        zip.closeEntry();
      }
      return HexFormat.of().withUpperCase().formatHex(bytes.toByteArray());
    } catch (IllegalArgumentException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** "castable as xs:hexBinary". */
  public static boolean isHexBinary(String s) {
    return s != null && !s.isEmpty() && s.length() % 2 == 0 && s.matches("[0-9a-fA-F]+");
  }

  /** Largest serialized merge options that can be embedded in a merged document. */
  public static final int MAX_OPTIONS_BYTES = 10 * 1024 * 1024;

  /** xdmp:zip-get(binary { $hex }, "merge-options.xml"). */
  public static Element unzipOptions(String hex) {
    try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(HexFormat.of().parseHex(hex)))) {
      long skipped = 0;
      byte[] buffer = new byte[8192];
      for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
        if (!entry.getName().equals("merge-options.xml")) {
          // getNextEntry() would inflate the rest of this entry without a limit
          for (int n = zip.read(buffer); n > 0; n = zip.read(buffer)) {
            skipped += n;
            if (skipped > MAX_OPTIONS_BYTES) {
              throw new IllegalStateException("other zip entries are larger than " + MAX_OPTIONS_BYTES + " bytes");
            }
          }
        } else {
          byte[] bytes = zip.readNBytes(MAX_OPTIONS_BYTES + 1);
          if (bytes.length > MAX_OPTIONS_BYTES) {
            throw new IllegalStateException("merge-options.xml is larger than " + MAX_OPTIONS_BYTES + " bytes");
          }
          return Xml.parse(new String(bytes, StandardCharsets.UTF_8)).getDocumentElement();
        }
      }
      return null;
    } catch (Exception e) {
      throw new IllegalStateException("Cannot read merge options stored in the merged document", e);
    }
  }
}
