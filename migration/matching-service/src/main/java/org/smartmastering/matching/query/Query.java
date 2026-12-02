package org.smartmastering.matching.query;

import java.util.ArrayList;
import java.util.List;

/**
 * The subset of cts:query constructors that the matching libraries build. The same tree is translated to the
 * OpenSearch query DSL (candidate search) and evaluated in memory against a document (cts:contains / cts:walk).
 */
public sealed interface Query {

  /**
   * cts:element-value-query (json=false) or cts:json-property-value-query (json=true), "case-insensitive".
   *
   * @param wildcarded treat * and ? in the texts as wildcards; only set by algorithms that build patterns
   */
  record Value(String name, boolean json, List<String> texts, double weight, boolean wildcarded) implements Query {}

  /** cts:range-query($references, "=", $values, (), $weight). */
  record Range(List<IndexReference> references, List<String> values, double weight) implements Query {}

  record And(List<Query> queries) implements Query {}

  record Or(List<Query> queries) implements Query {}

  record AndNot(Query positive, Query negative) implements Query {}

  record Collection(String uri) implements Query {}

  record Documents(List<String> uris) implements Query {}

  /**
   * Weights of every weighted query inside q, as match-impl:search collects them with cts:element-walk over
   * $QUERIES_WITH_WEIGHT. And/or queries carry no weight of their own.
   */
  static List<Double> weights(Query q) {
    List<Double> out = new ArrayList<>();
    collectWeights(q, out);
    return out;
  }

  private static void collectWeights(Query q, List<Double> out) {
    switch (q) {
      case Value v -> out.add(v.weight());
      case Range r -> out.add(r.weight());
      case And a -> a.queries().forEach(c -> collectWeights(c, out));
      case Or o -> o.queries().forEach(c -> collectWeights(c, out));
      case AndNot n -> {
        collectWeights(n.positive(), out);
        collectWeights(n.negative(), out);
      }
      case Collection c -> { }
      case Documents d -> { }
    }
  }

  /** match-impl:strip-query-weights: every weight becomes 0. */
  static Query stripWeights(Query q) {
    return switch (q) {
      case Value v -> new Value(v.name(), v.json(), v.texts(), 0, v.wildcarded());
      case Range r -> new Range(r.references(), r.values(), 0);
      case And a -> new And(a.queries().stream().map(Query::stripWeights).toList());
      case Or o -> new Or(o.queries().stream().map(Query::stripWeights).toList());
      case AndNot n -> new AndNot(stripWeights(n.positive()), stripWeights(n.negative()));
      case Collection c -> c;
      case Documents d -> d;
    };
  }

  /** Every value and range query inside q. */
  static List<Query> leaves(Query q) {
    List<Query> out = new ArrayList<>();
    switch (q) {
      case Value v -> out.add(v);
      case Range r -> out.add(r);
      case And a -> a.queries().forEach(c -> out.addAll(leaves(c)));
      case Or o -> o.queries().forEach(c -> out.addAll(leaves(c)));
      case AndNot n -> out.addAll(leaves(n.positive()));
      case Collection c -> { }
      case Documents d -> { }
    }
    return out;
  }
}
