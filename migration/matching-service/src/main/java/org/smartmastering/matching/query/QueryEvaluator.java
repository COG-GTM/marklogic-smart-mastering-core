package org.smartmastering.matching.query;

import java.util.ArrayList;
import java.util.List;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.ContentDocument.Leaf;

/**
 * In-memory replacement for cts:contains (does this document satisfy the query?) and cts:walk (which nodes
 * satisfied it?). "scoped" reproduces match-impl:instance-query-wrapper: only nodes below es:instance / "instance"
 * count.
 */
public final class QueryEvaluator {
  private QueryEvaluator() {}

  public static boolean contains(ContentDocument doc, Query q, boolean scoped) {
    return switch (q) {
      case Query.Value v -> doc.leaves().stream().anyMatch(l -> matches(v, l, scoped));
      case Query.Range r -> doc.leaves().stream().anyMatch(l -> matches(r, l, scoped));
      case Query.And a -> a.queries().stream().allMatch(c -> contains(doc, c, scoped));
      case Query.Or o -> o.queries().stream().anyMatch(c -> contains(doc, c, scoped));
      case Query.AndNot n -> contains(doc, n.positive(), scoped) && !contains(doc, n.negative(), scoped);
      case Query.Collection c -> throw new IllegalArgumentException("collection queries are resolved by the index");
      case Query.Documents d -> d.uris().contains(doc.uri());
    };
  }

  /** Paths of the nodes matched by any value or range query inside q, in document order, each node once. */
  public static List<String> walk(ContentDocument doc, Query q, boolean scoped) {
    List<Query> leafQueries = Query.leaves(q);
    List<String> out = new ArrayList<>();
    for (Leaf l : doc.leaves()) {
      for (Query lq : leafQueries) {
        boolean hit = lq instanceof Query.Value v ? matches(v, l, scoped) : matches((Query.Range) lq, l, scoped);
        if (hit) {
          out.add(l.path());
          break;
        }
      }
    }
    return out;
  }

  static boolean matches(Query.Value q, Leaf l, boolean scoped) {
    if (scoped && !l.inInstance()) return false;
    if (!l.name().equals(q.name())) return false;
    if (!q.json()) {
      return l.type() == 'x' && textMatches(q, l.text());
    }
    return switch (l.type()) {
      case 's' -> textMatches(q, l.text());
      case 'n' -> {
        String n = Terms.numberKey(l.text());
        yield n != null && Terms.numberKeys(q.texts()).contains(n);
      }
      case 'b' -> Terms.booleans(q.texts()).contains(Boolean.valueOf(l.text()));
      default -> false;
    };
  }

  private static boolean textMatches(Query.Value q, String value) {
    String key = Terms.valueKey(value);
    for (String t : q.texts()) {
      String pattern = Terms.valueKey(t);
      boolean wildcard = q.wildcarded() && Terms.hasWildcard(pattern);
      if (wildcard ? Terms.wildcardMatch(pattern, key) : pattern.equals(key)) return true;
    }
    return false;
  }

  static boolean matches(Query.Range q, Leaf l, boolean scoped) {
    if (scoped && !l.inInstance()) return false;
    for (IndexReference ref : q.references()) {
      if (!l.name().equals(ref.name())) continue;
      if ((ref.kind() == IndexReference.Kind.ELEMENT) != (l.type() == 'x')) continue;
      IndexReference.Comparison cmp = ref.comparison();
      if (cmp == IndexReference.Comparison.NUMERIC) {
        String n = Terms.numberKey(l.text());
        if (n != null && Terms.numberKeys(q.values()).contains(n)) return true;
      } else {
        String key = Terms.rangeKey(cmp, l.text());
        for (String v : q.values()) {
          if (Terms.rangeKey(cmp, v).equals(key)) return true;
        }
      }
    }
    return false;
  }
}
