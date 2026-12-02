package schemadiscovery.profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import schemadiscovery.profile.ProfileReport.Ambiguity;
import schemadiscovery.profile.ProfileReport.CollectionProfile;
import schemadiscovery.profile.ProfileReport.Evidence;
import schemadiscovery.profile.ProfileReport.FieldProfile;

/** Renders a {@link ProfileReport} as Markdown for people. */
public final class ProfileMarkdown {

  private ProfileMarkdown() {}

  public static String render(ProfileReport report) {
    StringBuilder sb = new StringBuilder();
    sb.append("# Profile of corpus `").append(report.corpus()).append("`")
        .append(report.synthetic() ? " (SYNTHETIC)" : "").append("\n\n");
    if (report.description() != null) {
      sb.append(report.description()).append("\n\n");
    }
    for (CollectionProfile c : report.collections()) {
      collection(sb, c);
    }
    return sb.toString();
  }

  private static void collection(StringBuilder sb, CollectionProfile c) {
    sb.append("## Collection `").append(c.name()).append("`\n\n");
    sb.append("- Documents read: ").append(c.documents()).append(" ").append(c.documentsByFormat()).append("\n");
    sb.append("- Documents whose bytes repeat an earlier document: ").append(c.duplicateContentDocuments()).append("\n");
    sb.append("- Records profiled: ").append(c.recordsProfiled()).append(" ").append(c.recordsByFormat()).append("\n");
    sb.append("- Documents not profiled: ").append(c.notProfiled().size()).append("\n");
    sb.append("- Record roots: ").append(c.recordRoots().isEmpty() ? "(whole document)" : code(c.recordRoots())).append("\n");
    sb.append("- Leaf fields by classification: ").append(c.fieldsByClassification()).append("\n");
    sb.append("- Ambiguities by code: ").append(c.ambiguitiesByCode()).append("\n\n");

    sb.append("### Root shapes\n\n| Document starts with | Format | Documents | Example |\n|---|---|---:|---|\n");
    c.rootShapes().forEach(r -> sb.append("| `").append(r.root()).append("` | ").append(r.format()).append(" | ")
        .append(r.documents()).append(" | `").append(r.example()).append("` |\n"));
    sb.append("\n");

    if (!c.notProfiled().isEmpty()) {
      sb.append("### Documents not profiled\n\n| Document | Reason | Detail |\n|---|---|---|\n");
      c.notProfiled().forEach(s -> sb.append("| `").append(s.uri()).append("` | ").append(s.reason()).append(" | ")
          .append(cell(s.detail())).append(" |\n"));
      sb.append("\n");
    }

    sb.append("### Fields\n\n");
    sb.append("Paths without a leading `/` are relative to the record root; paths with one are outside it. ")
        .append("Containers (paths that only hold nested objects) are omitted here and kept in the JSON report.\n\n");
    sb.append("| Field path | Class | Observed types | Presence | Card. | Distinct | Formats | Examples | Ambiguities |\n");
    sb.append("|---|---|---|---:|---|---:|---|---|---|\n");
    for (FieldProfile f : c.fields()) {
      if (f.container()) {
        continue;
      }
      sb.append("| `").append(f.path()).append("` | ").append(f.classification()).append(" | ")
          .append(cell(counts(f.types(), 6))).append(" | ")
          .append(f.documentsPresent()).append("/").append(c.recordsProfiled())
          .append(" (").append(String.format(Locale.ROOT, "%.1f%%", f.presenceRate() * 100)).append(") | ")
          .append(f.cardinality()).append(" | ")
          .append(f.distinctValues()).append(f.distinctValuesCapped() ? "+" : "").append(" | ")
          .append(cell(formats(f.formats()))).append(" | ")
          .append(cell(String.join("; ", f.examples()))).append(" | ")
          .append(String.join(", ", f.ambiguities().stream()
              .map(a -> a.severity().equals(Profiler.WARN) ? "**" + a.code() + "**" : a.code()).toList()))
          .append(" |\n");
    }
    sb.append("\n");

    sb.append("### Ambiguities with evidence\n\n");
    sb.append("WARN means a decision is needed before the field can be typed; INFO is worth knowing. ")
        .append("Every WARN is listed, and every INFO that has evidence; OPTIONAL, ROOT_SPECIFIC and ")
        .append("NAMESPACE_VARIANT are in the Fields table (and in full in profile.json). A path that exists ")
        .append("in only one format is listed once, at its topmost element.\n\n");
    sb.append("| Field path | Code | Severity | What was observed | Evidence (document: value) |\n|---|---|---|---|---|\n");
    for (String severity : List.of(Profiler.WARN, Profiler.INFO)) {
      for (FieldProfile f : c.fields()) {
        for (Ambiguity a : f.ambiguities()) {
          if (!a.severity().equals(severity) || (severity.equals(Profiler.INFO) && a.evidence().isEmpty())) {
            continue;
          }
          if (a.detail().startsWith(Profiler.ONLY_IN) && parentSaysTheSame(c, f, a)) {
            continue;
          }
          List<String> ev = new ArrayList<>();
          for (Evidence e : a.evidence()) {
            ev.add("`" + e.uri() + "`: " + e.value());
          }
          sb.append("| `").append(f.path()).append("` | ").append(a.code()).append(" | ").append(a.severity())
              .append(" | ").append(cell(a.detail())).append(" | ").append(cell(String.join("<br>", ev))).append(" |\n");
        }
      }
    }
    sb.append("\n");
  }

  /** "exists only in XML" on a parent already covers everything below it. */
  private static boolean parentSaysTheSame(CollectionProfile c, FieldProfile f, Ambiguity a) {
    int slash = f.path().lastIndexOf('/');
    FieldProfile parent = slash <= 0 ? null : c.field(f.path().substring(0, slash));
    Ambiguity pa = parent == null ? null : parent.ambiguity(Profiler.XML_VS_JSON);
    String format = a.detail().substring(Profiler.ONLY_IN.length()).split(" ")[0];
    return pa != null && pa.detail().startsWith(Profiler.ONLY_IN + format);
  }

  private static String formats(Map<String, Integer> formats) {
    if (formats.size() > 6 || formats.keySet().stream().anyMatch(k -> k.length() > 30)) {
      return formats.size() + " different shapes";
    }
    return counts(formats, 6);
  }

  private static String counts(Map<String, Integer> counts, int limit) {
    List<String> parts = new ArrayList<>();
    counts.entrySet().stream()
        .sorted((a, b) -> b.getValue() - a.getValue())
        .limit(limit)
        .forEach(e -> parts.add(e.getKey() + " x" + e.getValue()));
    if (counts.size() > limit) {
      parts.add("+" + (counts.size() - limit) + " more");
    }
    return String.join(", ", parts);
  }

  private static String code(List<String> values) {
    return String.join(", ", values.stream().map(v -> "`" + v + "`").toList());
  }

  private static String cell(String s) {
    return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
  }
}
