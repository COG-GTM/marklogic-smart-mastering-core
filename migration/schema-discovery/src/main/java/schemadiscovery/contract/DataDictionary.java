package schemadiscovery.contract;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Extractor;
import schemadiscovery.extract.Schema;
import schemadiscovery.profile.ProfileReport;
import schemadiscovery.profile.ProfileReport.CollectionProfile;
import schemadiscovery.profile.ProfileReport.FieldProfile;
import schemadiscovery.profile.Profiler;

/**
 * The data dictionary a consumer reads: for every field, where it came from, how often it was
 * there, how it is stored, and what is known to be ambiguous about it. Generated from the profile
 * and the decisions, never written by hand.
 */
public final class DataDictionary {

  /** Typed column; the profile found nothing that needed a decision. */
  public static final String TYPED_CLEAN = "typed-clean";
  /** Typed column over an ambiguous source; only values that fit were loaded, the rest were rejected. */
  public static final String TYPED_AFTER_DECISION = "typed-after-decision";
  /** Stored as found in JSONB; the consumer must handle the listed variants. */
  public static final String AS_FOUND = "as-found";
  /** Free text: searchable, not typed. */
  public static final String FREE_TEXT = "free-text";
  /** No decision was made for this path; stored as found under variable._unmapped. */
  public static final String UNMAPPED = "unmapped";
  /** Outside the record root; only available in the preserved original document. */
  public static final String ORIGINAL_ONLY = "original-only";

  public record Note(String sourcePath, String code, String severity, String detail) {}

  /**
   * @param field where the consumer finds it in an API record, e.g. "severity" or "variable.reporter"
   * @param jsonTypes JSON types a consumer can receive at this location
   * @param presenceRate share of profiled records carrying at least one of the source paths
   * @param trust one of the constants of this class
   */
  public record Row(String field, String storage, String type, List<String> jsonTypes, boolean required,
                    List<String> sourcePaths, int recordsPresent, int records, double presenceRate,
                    String classification, String trust, List<Note> ambiguities, String decision) {}

  public record Dictionary(String corpus, boolean synthetic, String entity, String table, String description,
                           int documents, int recordsProfiled, List<Row> rows) {}

  private DataDictionary() {}

  public static Dictionary build(ProfileReport report, Decisions.Entity entity) {
    CollectionProfile profile = report.collection(entity.collection());
    List<Row> rows = new ArrayList<>();
    Set<String> mapped = new LinkedHashSet<>();

    for (Decisions.Field f : entity.fields()) {
      mapped.addAll(f.paths());
      List<Note> notes = new ArrayList<>();
      Set<String> jsonTypes = new TreeSet<>();
      int present = 0;
      String classification = null;
      for (String path : f.paths()) {
        FieldProfile fp = profile.field(path);
        if (fp == null) {
          notes.add(new Note(path, "NOT_OBSERVED", Profiler.INFO, "the profile never saw this path"));
          continue;
        }
        present += fp.documentsPresent();
        classification = worse(classification, fp.classification());
        fp.ambiguities().forEach(a -> notes.add(new Note(path, a.code(), a.severity(), a.detail())));
        jsonTypes.addAll(jsonTypes(fp));
      }
      present = Math.min(present, profile.recordsProfiled());
      boolean warned = notes.stream().anyMatch(n -> n.severity().equals(Profiler.WARN));
      String storage;
      String type;
      String trust;
      List<String> types;
      switch (f.role()) {
        case Decisions.COLUMN -> {
          storage = "PostgreSQL column " + entity.table() + "." + f.name() + " " + Schema.sqlType(f.type())
              + (f.isRequired() ? " NOT NULL" : "");
          type = f.type();
          trust = warned ? TYPED_AFTER_DECISION : TYPED_CLEAN;
          types = new ArrayList<>(List.of(switch (f.type()) {
            case Decisions.INTEGER -> "integer";
            case Decisions.DECIMAL -> "number";
            default -> "string";
          }));
          if (!f.isRequired()) {
            types.add("null");
          }
        }
        case Decisions.FULLTEXT -> {
          storage = "OpenSearch index " + entity.table() + " field " + f.name()
              + " (text, english analyzer); copy in PostgreSQL " + entity.table() + ".fulltext";
          type = "array of text";
          trust = FREE_TEXT;
          types = List.of("array");
        }
        default -> {
          storage = "PostgreSQL JSONB " + entity.table() + ".variable";
          type = "json (as found)";
          trust = AS_FOUND;
          if (f.paths().size() > 1 || jsonTypes.isEmpty()) {
            jsonTypes.add("array");
          }
          types = new ArrayList<>(jsonTypes);
        }
      }
      String location = f.role().equals(Decisions.COLUMN) ? f.name()
          : (f.role().equals(Decisions.FULLTEXT) ? "fulltext." : "variable.") + f.name();
      rows.add(new Row(location, storage, type, types, f.isRequired(), f.paths(), present,
          profile.recordsProfiled(), rate(present, profile.recordsProfiled()),
          classification == null ? ProfileReport.SEMI_STRUCTURED : classification, trust, notes, decisionText(f)));
    }

    for (FieldProfile fp : profile.fields()) {
      if (fp.container() || isMapped(fp.path(), mapped)) {
        continue;
      }
      // without record roots the whole document is the record, so nothing is outside it
      boolean outside = fp.path().startsWith("/") && !profile.recordRoots().isEmpty();
      String relative = fp.path().startsWith("/") ? fp.path().substring(1) : fp.path();
      List<Note> notes = fp.ambiguities().stream()
          .map(a -> new Note(fp.path(), a.code(), a.severity(), a.detail())).toList();
      rows.add(new Row(
          outside ? "(original document) " + fp.path() : "variable." + Extractor.UNMAPPED + "." + relative,
          outside ? "preserved original only (" + Schema.SOURCE_TABLE + ".content)"
              : "PostgreSQL JSONB " + entity.table() + ".variable",
          "json (as found)", new ArrayList<>(jsonTypes(fp)), false, List.of(fp.path()), fp.documentsPresent(),
          profile.recordsProfiled(), fp.presenceRate(), fp.classification(),
          outside ? ORIGINAL_ONLY : UNMAPPED, notes,
          outside ? "no decision: outside the record root, not extracted" : "no decision: kept as found"));
    }
    return new Dictionary(report.corpus(), report.synthetic(), entity.entity(), entity.table(),
        entity.description(), profile.documents(), profile.recordsProfiled(), rows);
  }

  /** JSON types the extractor can emit for a path stored as found. XML leaves always stay strings. */
  static Set<String> jsonTypes(FieldProfile fp) {
    Set<String> out = new TreeSet<>();
    fp.typesByFormat().forEach((format, types) -> types.keySet().forEach(label -> {
      switch (label) {
        case "object", "mixed" -> out.add("object");
        case "null" -> out.add("null");
        case "empty" -> {
          // empty XML element -> null; blank XML attribute or blank JSON string -> the string itself
          out.add("string");
          if (format.equals("XML")) {
            out.add("null");
          }
        }
        case "integer" -> out.add("integer");
        case "decimal" -> out.add("number");
        case "boolean" -> out.add("boolean");
        default -> out.add("string");
      }
    }));
    if (fp.cardinality().endsWith("n") || fp.jsonArrayDocuments() > 0) {
      out.add("array");
    }
    return out;
  }

  private static boolean isMapped(String path, Set<String> mapped) {
    return mapped.stream().anyMatch(m -> path.equals(m) || path.startsWith(m + "/"));
  }

  private static String decisionText(Decisions.Field f) {
    StringBuilder sb = new StringBuilder(f.role());
    if (f.type() != null) {
      sb.append(' ').append(f.type());
    }
    if (f.dateFormats() != null) {
      sb.append(", accepted date formats ").append(f.dateFormats());
    }
    if (f.rationale() != null) {
      sb.append(": ").append(f.rationale());
    }
    return sb.toString();
  }

  private static String worse(String a, String b) {
    List<String> order = List.of(ProfileReport.STRUCTURED, ProfileReport.SEMI_STRUCTURED, ProfileReport.UNSTRUCTURED);
    return a == null || order.indexOf(b) > order.indexOf(a) ? b : a;
  }

  private static double rate(int present, int records) {
    return records == 0 ? 0 : Math.round(present * 10000.0 / records) / 10000.0;
  }

  public static String markdown(Dictionary d) {
    StringBuilder sb = new StringBuilder();
    sb.append("# Data dictionary: `").append(d.entity()).append("`")
        .append(d.synthetic() ? " (SYNTHETIC corpus)" : "").append("\n\n");
    sb.append("Corpus `").append(d.corpus()).append("`, table `").append(d.table()).append("`. ")
        .append(d.recordsProfiled()).append(" of ").append(d.documents())
        .append(" documents were profiled as records. Presence is measured over those records.\n\n");
    sb.append("| Field | Type | Stored in | Source path(s) | Presence | Class | Trust | Known ambiguity | Decision |\n");
    sb.append("|---|---|---|---|---:|---|---|---|---|\n");
    for (Row r : d.rows()) {
      List<String> notes = new ArrayList<>();
      for (Note n : r.ambiguities()) {
        notes.add((n.severity().equals(Profiler.WARN) ? "**" + n.code() + "**" : n.code())
            + (r.sourcePaths().size() > 1 ? " (`" + n.sourcePath() + "`)" : "") + ": " + n.detail());
      }
      sb.append("| `").append(r.field()).append("` | ").append(r.type()).append(r.required() ? ", required" : "")
          .append(" | ").append(cell(r.storage())).append(" | ")
          .append(String.join(", ", r.sourcePaths().stream().map(p -> "`" + p + "`").toList())).append(" | ")
          .append(r.recordsPresent()).append("/").append(r.records())
          .append(String.format(Locale.ROOT, " (%.1f%%)", r.presenceRate() * 100)).append(" | ")
          .append(r.classification()).append(" | ").append(r.trust()).append(" | ")
          .append(cell(String.join("<br>", notes))).append(" | ").append(cell(r.decision())).append(" |\n");
    }
    sb.append("\nTrust levels: `typed-clean` typed column, nothing ambiguous was observed; ")
        .append("`typed-after-decision` typed column over an ambiguous source, non-conforming records were rejected; ")
        .append("`as-found` JSONB exactly as the source had it, variants listed; `free-text` searchable text; ")
        .append("`unmapped` no decision, kept as found; `original-only` not extracted, read the original document.\n");
    return sb.toString();
  }

  private static String cell(String s) {
    return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
  }
}
