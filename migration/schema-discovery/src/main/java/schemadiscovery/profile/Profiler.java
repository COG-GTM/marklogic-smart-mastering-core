package schemadiscovery.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import schemadiscovery.model.DocNode;
import schemadiscovery.model.DocParser;
import schemadiscovery.model.RecordLocator;
import schemadiscovery.model.SourceFormat;
import schemadiscovery.model.ValueTyper;
import schemadiscovery.profile.ProfileReport.Ambiguity;
import schemadiscovery.profile.ProfileReport.CollectionProfile;
import schemadiscovery.profile.ProfileReport.Evidence;
import schemadiscovery.profile.ProfileReport.FieldProfile;
import schemadiscovery.profile.ProfileReport.RootShape;
import schemadiscovery.profile.ProfileReport.Skipped;

/**
 * Reads documents that declare no schema and reports what is actually there, per field path.
 * It observes and counts; it never converts a value.
 */
public final class Profiler {

  public static final String WARN = "WARN";
  public static final String INFO = "INFO";

  public static final String TYPE_CONFLICT = "TYPE_CONFLICT";
  public static final String REPRESENTATION_CONFLICT = "REPRESENTATION_CONFLICT";
  public static final String XML_VS_JSON = "XML_VS_JSON";
  public static final String OPTIONAL = "OPTIONAL";
  public static final String NULLABLE = "NULLABLE";
  public static final String NEVER_VALUED = "NEVER_VALUED";
  public static final String SCALAR_VS_ARRAY = "SCALAR_VS_ARRAY";
  public static final String MULTI_VALUED = "MULTI_VALUED";
  public static final String MIXED_CONTENT = "MIXED_CONTENT";
  public static final String DATE_FORMAT_CONFLICT = "DATE_FORMAT_CONFLICT";
  public static final String DAY_MONTH_ORDER = "DAY_MONTH_ORDER";
  public static final String DIGITS_OR_DATE = "DIGITS_OR_DATE";
  public static final String NAMESPACE_VARIANT = "NAMESPACE_VARIANT";
  public static final String CASE_VARIANTS = "CASE_VARIANTS";
  public static final String ROOT_SPECIFIC = "ROOT_SPECIFIC";

  static final String ONLY_IN = "path exists only in ";

  static final int DISTINCT_CAP = 1000;
  static final int EXAMPLES = 3;
  static final int EXAMPLE_LENGTH = 70;

  private static final Set<String> NATIVE_JSON_TYPES =
      Set.of(ValueTyper.INTEGER, ValueTyper.DECIMAL, ValueTyper.BOOLEAN);

  private Profiler() {}

  public static ProfileReport profile(CorpusConfig config, java.nio.file.Path base) {
    List<CollectionProfile> out = new ArrayList<>();
    for (CorpusConfig.Collection c : config.collections()) {
      out.add(profileCollection(c.name(), c.recordRoots(), CorpusReader.read(base, c)));
    }
    return new ProfileReport(config.corpus(), config.synthetic(), config.description(), out);
  }

  public static CollectionProfile profileCollection(String name, List<String> recordRoots, List<SourceDoc> docs) {
    Run run = new Run();
    Map<String, Integer> docsByFormat = new TreeMap<>();
    Map<String, int[]> rootShapeCounts = new LinkedHashMap<>();
    Map<String, String> rootShapeExample = new LinkedHashMap<>();
    List<Skipped> skipped = new ArrayList<>();

    Set<String> contentSeen = new java.util.HashSet<>();
    int duplicates = 0;
    for (SourceDoc doc : docs) {
      docsByFormat.merge(doc.format().name(), 1, Integer::sum);
      if (!contentSeen.add(schemadiscovery.extract.Loader.sha256(doc.bytes()))) {
        duplicates++;
      }
      DocNode root;
      try {
        root = DocParser.parse(doc.bytes(), doc.format());
      } catch (DocParser.DocParseException e) {
        skipped.add(new Skipped(doc.uri(), "PARSE_ERROR", e.getMessage()));
        continue;
      }
      String shapeKey = RecordLocator.topLevel(root) + "\t" + doc.format();
      rootShapeCounts.computeIfAbsent(shapeKey, k -> new int[1])[0]++;
      rootShapeExample.putIfAbsent(shapeKey, doc.uri());

      RecordLocator.Located located = RecordLocator.locate(root, recordRoots);
      if (!located.found()) {
        skipped.add(new Skipped(doc.uri(), located.failure(), located.detail()));
        continue;
      }
      run.startRecord(doc, located.rootPath());
      if (located.record() == root) {
        run.walk(root, "/");
      } else {
        run.walk(located.record(), "");
        run.skip = located.record();
        run.walk(root, "/");
        run.skip = null;
      }
    }

    List<RootShape> shapes = new ArrayList<>();
    rootShapeCounts.forEach((k, v) -> {
      String[] parts = k.split("\t");
      shapes.add(new RootShape(parts[0], parts[1], v[0], rootShapeExample.get(k)));
    });

    List<FieldProfile> fields = run.finish();
    Map<String, Integer> byClass = new LinkedHashMap<>();
    for (String c : List.of(ProfileReport.STRUCTURED, ProfileReport.SEMI_STRUCTURED, ProfileReport.UNSTRUCTURED)) {
      byClass.put(c, 0);
    }
    Map<String, Integer> byCode = new TreeMap<>();
    for (FieldProfile f : fields) {
      if (!f.container()) {
        byClass.merge(f.classification(), 1, Integer::sum);
      }
      f.ambiguities().forEach(a -> byCode.merge(a.code(), 1, Integer::sum));
    }
    Map<String, Integer> recordsByFormat = new TreeMap<>();
    run.recordsByFormat.forEach((f, n) -> recordsByFormat.put(f.name(), n));
    return new CollectionProfile(name, docs.size(), docsByFormat, duplicates, recordRoots, run.records,
        recordsByFormat, shapes, skipped, byClass, byCode, fields);
  }

  /** Counters for one field path. */
  private static final class Acc {
    int docsPresent;
    String lastDoc;
    int occurrences;
    int occurrencesInLastDoc;
    int multiValuedDocs;
    Evidence multiValuedEvidence;
    int arrayDocs;
    int nonArrayDocs;
    String lastArrayDoc;
    String lastNonArrayDoc;
    Evidence arrayEvidence;
    Evidence nonArrayEvidence;
    final Map<SourceFormat, Integer> docsByFormat = new TreeMap<>();
    final Map<String, Integer> docsByRoot = new LinkedHashMap<>();
    final Map<String, Integer> types = new LinkedHashMap<>();
    final Map<SourceFormat, Map<String, Integer>> typesByFormat = new TreeMap<>();
    final Map<String, Integer> logical = new LinkedHashMap<>();
    final Map<SourceFormat, Set<String>> logicalByFormat = new TreeMap<>();
    final Map<String, Evidence> logicalEvidence = new LinkedHashMap<>();
    final Map<String, Evidence> labelEvidence = new LinkedHashMap<>();
    final Map<String, Integer> formats = new LinkedHashMap<>();
    final Map<String, Integer> dateFormats = new LinkedHashMap<>();
    final Map<String, Evidence> dateFormatEvidence = new LinkedHashMap<>();
    final Map<ValueTyper.SlashOrder, Integer> slash = new TreeMap<>();
    final Map<ValueTyper.SlashOrder, Evidence> slashEvidence = new TreeMap<>();
    final Set<String> distinct = new LinkedHashSet<>();
    boolean distinctCapped;
    final Map<String, Set<String>> caseFolded = new LinkedHashMap<>();
    final List<String> examples = new ArrayList<>();
    final Set<String> namespaces = new TreeSet<>();
    int minLength = Integer.MAX_VALUE;
    int maxLength = -1;
  }

  private static final class Run {
    final Map<String, Acc> accs = new LinkedHashMap<>();
    final Map<SourceFormat, Integer> recordsByFormat = new TreeMap<>();
    final Map<String, Integer> recordsByRoot = new LinkedHashMap<>();
    int records;
    String root;
    SourceDoc doc;
    DocNode skip;

    void startRecord(SourceDoc d, String rootPath) {
      doc = d;
      root = rootPath;
      recordsByRoot.merge(rootPath, 1, Integer::sum);
      records++;
      recordsByFormat.merge(d.format(), 1, Integer::sum);
    }

    /** Visits the children of an object-like node located at {@code path}. */
    void walk(DocNode node, String path) {
      Map<String, List<DocNode>> byName = new LinkedHashMap<>();
      for (DocNode c : node.children) {
        byName.computeIfAbsent(c.name, k -> new ArrayList<>()).add(c);
      }
      byName.forEach((childName, nodes) -> {
        String childPath = path.isEmpty() ? childName : path.equals("/") ? "/" + childName : path + "/" + childName;
        Acc acc = accs.computeIfAbsent(childPath, k -> new Acc());
        for (DocNode n : nodes) {
          observe(acc, n, childPath, false);
        }
      });
    }

    void observe(Acc acc, DocNode n, String path, boolean inArray) {
      if (!doc.uri().equals(acc.lastDoc)) {
        acc.lastDoc = doc.uri();
        acc.occurrencesInLastDoc = 0;
        acc.docsPresent++;
        acc.docsByFormat.merge(doc.format(), 1, Integer::sum);
        acc.docsByRoot.merge(root, 1, Integer::sum);
      }
      if (n.namespace != null) {
        acc.namespaces.add(n.namespace.isEmpty() ? "(none)" : n.namespace);
      }
      if (n.kind == DocNode.Kind.ARRAY) {
        if (!doc.uri().equals(acc.lastArrayDoc)) {
          acc.lastArrayDoc = doc.uri();
          acc.arrayDocs++;
          if (acc.arrayEvidence == null) {
            acc.arrayEvidence = new Evidence(doc.uri(), "array of " + n.children.size());
          }
        }
        for (DocNode item : n.children) {
          observe(acc, item, path, true);
        }
        return;
      }
      if (!inArray && doc.format() == SourceFormat.JSON && !doc.uri().equals(acc.lastNonArrayDoc)) {
        acc.lastNonArrayDoc = doc.uri();
        acc.nonArrayDocs++;
        if (acc.nonArrayEvidence == null) {
          acc.nonArrayEvidence = new Evidence(doc.uri(), display(n));
        }
      }
      acc.occurrences++;
      if (++acc.occurrencesInLastDoc == 2) {
        acc.multiValuedDocs++;
        if (acc.multiValuedEvidence == null) {
          acc.multiValuedEvidence = new Evidence(doc.uri(), "more than one value");
        }
      }

      String logical;
      String label;
      String format = null;
      switch (n.kind) {
        case OBJECT -> logical = label = "object";
        case MIXED -> logical = label = "mixed";
        case NULL -> logical = label = "null";
        case EMPTY -> logical = label = "empty";
        case BOOLEAN -> logical = label = ValueTyper.BOOLEAN;
        case NUMBER -> logical = label =
            n.text.matches("-?\\d+") ? ValueTyper.INTEGER : ValueTyper.DECIMAL;
        default -> {
          ValueTyper.Typed t = ValueTyper.type(n.text);
          logical = t.logicalType();
          boolean plain = logical.equals(ValueTyper.STRING) || logical.equals(ValueTyper.TEXT);
          label = plain ? logical : "string(" + logical + ")";
          if (logical.equals(ValueTyper.DATE)) {
            format = t.format();
            acc.dateFormats.merge(format, 1, Integer::sum);
            acc.dateFormatEvidence.putIfAbsent(format, new Evidence(doc.uri(), n.text));
            if (format.equals(ValueTyper.SLASH)) {
              ValueTyper.SlashOrder order = ValueTyper.slashOrder(n.text);
              acc.slash.merge(order, 1, Integer::sum);
              acc.slashEvidence.putIfAbsent(order, new Evidence(doc.uri(), n.text));
            }
          } else if (logical.equals(ValueTyper.DATETIME)) {
            format = t.format();
          } else if (!logical.equals(ValueTyper.TEXT)) {
            format = ValueTyper.shape(n.text);
          }
        }
      }
      acc.types.merge(label, 1, Integer::sum);
      acc.typesByFormat.computeIfAbsent(doc.format(), k -> new LinkedHashMap<>()).merge(label, 1, Integer::sum);
      acc.logical.merge(logical, 1, Integer::sum);
      acc.logicalByFormat.computeIfAbsent(doc.format(), k -> new TreeSet<>()).add(logical);
      Evidence ev = new Evidence(doc.uri(), display(n));
      acc.logicalEvidence.putIfAbsent(logical, ev);
      acc.labelEvidence.putIfAbsent(doc.format() + ":" + label, ev);
      if (format != null) {
        acc.formats.merge(format, 1, Integer::sum);
      }

      if (n.isScalar() || n.kind == DocNode.Kind.MIXED) {
        String v = n.text;
        acc.minLength = Math.min(acc.minLength, v.length());
        acc.maxLength = Math.max(acc.maxLength, v.length());
        if (acc.distinct.size() < DISTINCT_CAP) {
          if (acc.distinct.add(v) && acc.examples.size() < EXAMPLES) {
            acc.examples.add(truncate(v));
          }
        } else if (!acc.distinct.contains(v)) {
          acc.distinctCapped = true;
        }
        if (n.kind == DocNode.Kind.STRING && logical.equals(ValueTyper.STRING)) {
          acc.caseFolded.computeIfAbsent(v.strip().toLowerCase(Locale.ROOT), k -> new TreeSet<>()).add(v);
        }
      }
      if ((n.kind == DocNode.Kind.OBJECT || n.kind == DocNode.Kind.MIXED) && n != skip) {
        walk(n, path);
      }
    }

    List<FieldProfile> finish() {
      Map<String, String> classification = new LinkedHashMap<>();
      Map<String, List<Ambiguity>> ambiguities = new LinkedHashMap<>();
      accs.forEach((path, acc) -> {
        List<Ambiguity> list = ambiguitiesOf(path, acc);
        ambiguities.put(path, list);
        classification.put(path, classify(acc, list));
      });
      // a pure container is as structured as the least structured field below it
      List<String> paths = new ArrayList<>(accs.keySet());
      for (String path : paths) {
        if (!isContainer(accs.get(path))) {
          continue;
        }
        String prefix = path + "/";
        boolean allStructured = true;
        for (String other : paths) {
          if (other.startsWith(prefix) && !isContainer(accs.get(other))
              && !classification.get(other).equals(ProfileReport.STRUCTURED)) {
            allStructured = false;
          }
        }
        boolean warned = ambiguities.get(path).stream().anyMatch(a -> a.severity().equals(WARN));
        classification.put(path, allStructured && !warned && accs.get(path).multiValuedDocs == 0
            ? ProfileReport.STRUCTURED : ProfileReport.SEMI_STRUCTURED);
      }

      List<FieldProfile> fields = new ArrayList<>();
      accs.forEach((path, acc) -> {
        Map<String, Map<String, Integer>> byFormat = new TreeMap<>();
        acc.typesByFormat.forEach((f, m) -> byFormat.put(f.name(), m));
        boolean hasLength = acc.maxLength >= 0;
        fields.add(new FieldProfile(path, classification.get(path), isContainer(acc), acc.docsPresent,
            round4((double) acc.docsPresent / records), cardinality(path, acc), acc.occurrences, acc.arrayDocs,
            acc.types, byFormat, acc.formats, acc.distinct.size(), acc.distinctCapped,
            hasLength ? acc.minLength : null, hasLength ? acc.maxLength : null,
            acc.examples, new ArrayList<>(acc.namespaces), ambiguities.get(path)));
      });
      return fields;
    }

    private String cardinality(String path, Acc acc) {
      String min = acc.docsPresent >= records ? "1" : "0";
      String max = acc.multiValuedDocs > 0 ? "n" : "1";
      return min.equals(max) ? "1" : min + ".." + max;
    }

    private List<Ambiguity> ambiguitiesOf(String path, Acc acc) {
      List<Ambiguity> out = new ArrayList<>();
      Set<String> valued = valuedLogical(acc.logical.keySet());
      Set<String> merged = mergeCompatible(valued);
      if (merged.contains("mixed")) {
        // text with and without inline markup is reported once, as MIXED_CONTENT
        merged.remove(ValueTyper.TEXT);
        merged.remove(ValueTyper.STRING);
      }

      boolean digitsOrDate = merged.equals(Set.of(ValueTyper.INTEGER, ValueTyper.DATE))
          && acc.dateFormats.keySet().equals(Set.of(ValueTyper.BASIC_DATE));
      if (digitsOrDate) {
        out.add(new Ambiguity(DIGITS_OR_DATE, WARN,
            acc.logical.get(ValueTyper.DATE) + " values are 8 digits that form a valid yyyyMMdd date, "
                + acc.logical.get(ValueTyper.INTEGER) + " are digits that do not; "
                + "the field is either a number or a date and the data cannot say which",
            evidence(acc.logicalEvidence, List.of(ValueTyper.DATE, ValueTyper.INTEGER))));
      } else if (merged.size() > 1) {
        out.add(new Ambiguity(TYPE_CONFLICT, WARN, "observed " + counts(acc.logical, valued),
            evidence(acc.logicalEvidence, valued)));
      }

      if (acc.logical.containsKey("mixed")) {
        out.add(new Ambiguity(MIXED_CONTENT, WARN,
            acc.logical.get("mixed") + " of " + acc.occurrences
                + " occurrences interleave text with child elements",
            evidence(acc.logicalEvidence, List.of("mixed"))));
      }

      if (acc.dateFormats.size() > 1) {
        out.add(new Ambiguity(DATE_FORMAT_CONFLICT, WARN, "date formats " + acc.dateFormats,
            new ArrayList<>(acc.dateFormatEvidence.values())));
      } else if (!digitsOrDate && acc.dateFormats.keySet().equals(Set.of(ValueTyper.BASIC_DATE))) {
        out.add(new Ambiguity(DIGITS_OR_DATE, INFO,
            "all " + acc.dateFormats.get(ValueTyper.BASIC_DATE) + " values are 8 digits that form a valid "
                + "yyyyMMdd date; read as a date by inference only, nothing in the documents declares it",
            new ArrayList<>(acc.dateFormatEvidence.values())));
      }
      if (!acc.slash.isEmpty()) {
        out.add(new Ambiguity(DAY_MONTH_ORDER, WARN,
            "slash dates: " + acc.slash.getOrDefault(ValueTyper.SlashOrder.MONTH_FIRST, 0)
                + " only valid month-first, " + acc.slash.getOrDefault(ValueTyper.SlashOrder.DAY_FIRST, 0)
                + " only valid day-first, " + acc.slash.getOrDefault(ValueTyper.SlashOrder.AMBIGUOUS, 0)
                + " valid either way",
            new ArrayList<>(acc.slashEvidence.values())));
      }

      if (acc.arrayDocs > 0 && acc.nonArrayDocs > 0) {
        out.add(new Ambiguity(SCALAR_VS_ARRAY, WARN,
            "JSON array in " + acc.arrayDocs + " documents, single value in " + acc.nonArrayDocs,
            List.of(acc.arrayEvidence, acc.nonArrayEvidence)));
      }

      if (acc.multiValuedDocs > 0 && acc.multiValuedDocs < acc.docsPresent) {
        out.add(new Ambiguity(MULTI_VALUED, WARN,
            "more than one value in " + acc.multiValuedDocs + " of the " + acc.docsPresent
                + " records that have it, exactly one in the rest", List.of(acc.multiValuedEvidence)));
      }

      // the same logical type written natively and as a string inside JSON
      Map<String, Integer> json = acc.typesByFormat.getOrDefault(SourceFormat.JSON, Map.of());
      for (String t : NATIVE_JSON_TYPES) {
        if (json.containsKey(t) && json.containsKey("string(" + t + ")")) {
          out.add(new Ambiguity(REPRESENTATION_CONFLICT, WARN,
              "JSON writes " + t + " natively " + json.get(t) + " times and as a quoted string "
                  + json.get("string(" + t + ")") + " times",
              evidence(acc.labelEvidence, List.of("JSON:" + t, "JSON:string(" + t + ")"))));
        }
      }

      int jsonRecords = recordsByFormat.getOrDefault(SourceFormat.JSON, 0);
      int xmlRecords = recordsByFormat.getOrDefault(SourceFormat.XML, 0);
      if (jsonRecords > 0 && xmlRecords > 0) {
        int inJson = acc.docsByFormat.getOrDefault(SourceFormat.JSON, 0);
        int inXml = acc.docsByFormat.getOrDefault(SourceFormat.XML, 0);
        Set<String> jsonTypes = numberFamily(valuedLogical(acc.logicalByFormat.getOrDefault(SourceFormat.JSON, Set.of())));
        Set<String> xmlTypes = numberFamily(valuedLogical(acc.logicalByFormat.getOrDefault(SourceFormat.XML, Set.of())));
        if (inJson == 0 || inXml == 0) {
          out.add(new Ambiguity(XML_VS_JSON, WARN,
              ONLY_IN + (inJson == 0 ? "XML" : "JSON") + " documents (JSON " + inJson + "/"
                  + jsonRecords + ", XML " + inXml + "/" + xmlRecords + ")",
              List.of(acc.logicalEvidence.values().iterator().next())));
        } else if (!jsonTypes.isEmpty() && !xmlTypes.isEmpty() && !jsonTypes.equals(xmlTypes)) {
          out.add(new Ambiguity(XML_VS_JSON, WARN, "JSON carries " + jsonTypes + ", XML carries " + xmlTypes,
              firstPerFormat(acc)));
        } else {
          Set<String> nativeInJson = new TreeSet<>(json.keySet());
          nativeInJson.retainAll(NATIVE_JSON_TYPES);
          if (!nativeInJson.isEmpty()) {
            out.add(new Ambiguity(XML_VS_JSON, INFO,
                "JSON declares " + nativeInJson + " natively; XML carries the same values as untyped text",
                firstPerFormat(acc)));
          }
        }
      }

      if (recordsByRoot.size() > 1 && acc.docsByRoot.size() == 1 && !path.startsWith("/")) {
        String only = acc.docsByRoot.keySet().iterator().next();
        out.add(new Ambiguity(ROOT_SPECIFIC, INFO,
            "only in records rooted at " + only + " (" + acc.docsPresent + " of " + recordsByRoot.get(only)
                + "); a differently named field may carry the same meaning under the other roots", List.of()));
      }
      if (acc.docsPresent < records) {
        out.add(new Ambiguity(OPTIONAL, INFO,
            "present in " + acc.docsPresent + " of " + records + " records", List.of()));
      }
      int nulls = acc.logical.getOrDefault("null", 0);
      int empties = acc.logical.getOrDefault("empty", 0);
      if (nulls + empties > 0) {
        if (valued.isEmpty()) {
          out.add(new Ambiguity(NEVER_VALUED, WARN,
              "all " + acc.occurrences + " occurrences are null or empty; no type can be inferred",
              evidence(acc.logicalEvidence, List.of("null", "empty"))));
        } else {
          out.add(new Ambiguity(NULLABLE, INFO,
              "JSON null " + nulls + " times, empty element or empty string " + empties + " times",
              evidence(acc.logicalEvidence, List.of("null", "empty"))));
        }
      }

      if (acc.namespaces.size() > 1) {
        out.add(new Ambiguity(NAMESPACE_VARIANT, INFO,
            "same element name in " + acc.namespaces.size() + " XML namespaces: " + acc.namespaces, List.of()));
      }
      List<String> variants = new ArrayList<>();
      acc.caseFolded.values().stream().filter(s -> s.size() > 1).forEach(s -> variants.add(String.join(" / ", s)));
      if (!variants.isEmpty()) {
        out.add(new Ambiguity(CASE_VARIANTS, INFO,
            "values that differ only by letter case or spacing: "
                + String.join("; ", variants.subList(0, Math.min(3, variants.size()))),
            List.of()));
      }
      return out;
    }

    private static String classify(Acc acc, List<Ambiguity> ambiguities) {
      Set<String> valued = valuedLogical(acc.logical.keySet());
      if (valued.isEmpty()) {
        return ProfileReport.SEMI_STRUCTURED;
      }
      int valuedCount = 0;
      for (String t : valued) {
        valuedCount += acc.logical.get(t);
      }
      int free = acc.logical.getOrDefault(ValueTyper.TEXT, 0) + acc.logical.getOrDefault("mixed", 0);
      if (free * 2 >= valuedCount) {
        return ProfileReport.UNSTRUCTURED;
      }
      boolean warned = ambiguities.stream().anyMatch(a -> a.severity().equals(WARN));
      boolean scalarOnly = !valued.contains("object") && !valued.contains("mixed");
      return !warned && scalarOnly && mergeCompatible(valued).size() == 1 && acc.multiValuedDocs == 0
          ? ProfileReport.STRUCTURED : ProfileReport.SEMI_STRUCTURED;
    }

    private static boolean isContainer(Acc acc) {
      return acc.logical.keySet().equals(Set.of("object"));
    }

    private static List<Evidence> firstPerFormat(Acc acc) {
      List<Evidence> out = new ArrayList<>();
      Set<String> seen = new LinkedHashSet<>();
      acc.labelEvidence.forEach((k, v) -> {
        String label = k.substring(k.indexOf(':') + 1);
        if (!label.equals("null") && !label.equals("empty") && seen.add(k.substring(0, k.indexOf(':')))) {
          out.add(v);
        }
      });
      return out;
    }
  }

  private static Set<String> valuedLogical(Set<String> logical) {
    Set<String> out = new TreeSet<>(logical);
    out.remove("null");
    out.remove("empty");
    return out;
  }

  /** integer widens to decimal and a short string is the same type as a long one. */
  private static Set<String> mergeCompatible(Set<String> logical) {
    Set<String> out = new TreeSet<>(logical);
    if (out.contains(ValueTyper.DECIMAL)) {
      out.remove(ValueTyper.INTEGER);
    }
    if (out.contains(ValueTyper.TEXT)) {
      out.remove(ValueTyper.STRING);
    }
    return out;
  }

  private static Set<String> numberFamily(Set<String> logical) {
    Set<String> out = mergeCompatible(logical);
    if (out.remove(ValueTyper.INTEGER) | out.remove(ValueTyper.DECIMAL)) {
      out.add("number");
    }
    return out;
  }

  private static String counts(Map<String, Integer> counts, Set<String> keys) {
    List<String> parts = new ArrayList<>();
    counts.forEach((k, v) -> {
      if (keys.contains(k)) {
        parts.add(k + " x" + v);
      }
    });
    return String.join(", ", parts);
  }

  private static List<Evidence> evidence(Map<String, Evidence> byKey, java.util.Collection<String> keys) {
    List<Evidence> out = new ArrayList<>();
    for (String k : keys) {
      if (byKey.containsKey(k)) {
        out.add(byKey.get(k));
      }
    }
    return out;
  }

  private static String display(DocNode n) {
    return switch (n.kind) {
      case OBJECT -> "{object: " + String.join(", ", n.children.stream().map(c -> c.name).distinct().toList()) + "}";
      case ARRAY -> "[array of " + n.children.size() + "]";
      case NULL -> "null";
      case EMPTY -> "(empty)";
      case STRING -> "\"" + truncate(n.text) + "\"";
      case MIXED -> "mixed: \"" + truncate(n.text) + "\"";
      default -> n.text;
    };
  }

  private static String truncate(String s) {
    return s.length() <= EXAMPLE_LENGTH ? s : s.substring(0, EXAMPLE_LENGTH) + "...";
  }

  private static double round4(double d) {
    return Math.round(d * 10000.0) / 10000.0;
  }
}
