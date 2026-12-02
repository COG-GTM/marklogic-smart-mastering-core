package schemadiscovery.decide;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import schemadiscovery.model.ValueTyper;
import schemadiscovery.profile.ProfileReport;
import schemadiscovery.profile.ProfileReport.CollectionProfile;
import schemadiscovery.profile.ProfileReport.FieldProfile;
import schemadiscovery.profile.Profiler;

/**
 * Turns a profile into a draft of {@link Decisions}. The draft is deliberately conservative: a field
 * only becomes a typed column when the profile found nothing that needs a decision. Everything else
 * is parked in JSONB or full text for a person to review.
 */
public final class DecisionProposer {

  private DecisionProposer() {}

  public static Decisions propose(ProfileReport report) {
    List<Decisions.Entity> entities = new ArrayList<>();
    for (CollectionProfile c : report.collections()) {
      List<Decisions.Field> fields = new ArrayList<>();
      Set<String> names = new LinkedHashSet<>(Decisions.RESERVED);
      Set<String> covered = new LinkedHashSet<>();
      for (FieldProfile f : c.fields()) {
        boolean outsideRecord = f.path().startsWith("/") && !c.recordRoots().isEmpty();
        if (outsideRecord || f.container() || isBelow(f.path(), covered)) {
          continue;
        }
        String repeated = repeatedAncestor(c, f.path());
        if (repeated != null) {
          // a field inside a repeating group cannot be a single-valued column: keep the whole group
          fields.add(new Decisions.Field(uniqueName(repeated, names), List.of(repeated), Decisions.JSONB, null,
              null, null, "proposed: repeating group, kept whole"));
          covered.add(repeated);
          continue;
        }
        String name = uniqueName(f.path(), names);
        boolean warned = f.ambiguities().stream().anyMatch(a -> a.severity().equals(Profiler.WARN));
        if (f.classification().equals(ProfileReport.UNSTRUCTURED)) {
          fields.add(new Decisions.Field(name, List.of(f.path()), Decisions.FULLTEXT, null, null, null,
              "proposed: profiled as unstructured (" + f.types().keySet() + ")"));
          covered.add(f.path());
        } else if (f.classification().equals(ProfileReport.STRUCTURED) && !warned
            && !f.types().containsKey(ValueTyper.BOOLEAN)) {
          String type = columnType(f);
          fields.add(new Decisions.Field(name, List.of(f.path()), Decisions.COLUMN, type,
              f.presenceRate() == 1.0 && !f.has(Profiler.NULLABLE) ? Boolean.TRUE : null,
              type.equals(Decisions.DATE) ? new ArrayList<>(f.formats().keySet()) : null,
              "proposed: one type, no WARN ambiguity, present in "
                  + f.documentsPresent() + "/" + c.recordsProfiled()));
        } else {
          fields.add(new Decisions.Field(name, List.of(f.path()), Decisions.JSONB, null, null, null,
              "proposed: needs review, " + f.ambiguities().stream()
                  .filter(a -> a.severity().equals(Profiler.WARN)).map(a -> a.code()).toList()));
          covered.add(f.path());
        }
      }
      entities.add(new Decisions.Entity(safe(c.name()), c.name(),
          "DRAFT proposed by the profiler; review before use", fields));
    }
    return new Decisions(report.corpus(), entities);
  }

  private static String columnType(FieldProfile f) {
    Set<String> types = f.types().keySet();
    if (types.stream().anyMatch(t -> t.contains(ValueTyper.DATE) && !t.contains(ValueTyper.DATETIME))) {
      return Decisions.DATE;
    }
    if (types.stream().anyMatch(t -> t.contains(ValueTyper.DECIMAL))) {
      return Decisions.DECIMAL;
    }
    if (types.stream().anyMatch(t -> t.contains(ValueTyper.INTEGER))) {
      return Decisions.INTEGER;
    }
    return Decisions.TEXT;
  }

  private static String repeatedAncestor(CollectionProfile c, String path) {
    for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) {
      FieldProfile ancestor = c.field(path.substring(0, i));
      if (ancestor != null && (ancestor.cardinality().endsWith("n") || ancestor.jsonArrayDocuments() > 0)) {
        return ancestor.path();
      }
    }
    return null;
  }

  private static boolean isBelow(String path, Set<String> covered) {
    return covered.stream().anyMatch(c -> path.startsWith(c + "/"));
  }

  private static String uniqueName(String path, Set<String> taken) {
    String leaf = path.substring(path.lastIndexOf('/') + 1);
    String name = safe(leaf);
    if (!taken.add(name)) {
      name = safe(path);
      int i = 2;
      String base = name;
      while (!taken.add(name)) {
        name = base + "_" + i++;
      }
    }
    return name;
  }

  static String safe(String raw) {
    String s = raw.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase()
        .replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    if (s.isEmpty() || !Character.isLetter(s.charAt(0))) {
      s = "f_" + s;
    }
    return s.length() > 40 ? s.substring(0, 40) : s;
  }
}
