package org.smartmastering.matching.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.smartmastering.matching.query.IndexReference;
import org.smartmastering.matching.query.Query;
import org.smartmastering.matching.query.Terms;

/**
 * Translates the cts:query subset into the OpenSearch query DSL. Each document is indexed with one nested
 * "leaves" entry per scalar node, so a value or range query becomes a nested query on a single leaf.
 */
public final class OpenSearchQueryBuilder {
  private static final ObjectMapper JSON = new ObjectMapper();

  private OpenSearchQueryBuilder() {}

  /** @param scoped apply match-impl:instance-query-wrapper to every value and range query */
  public static ObjectNode toDsl(Query q, boolean scoped) {
    return switch (q) {
      case Query.Value v -> value(v, scoped);
      case Query.Range r -> range(r, scoped);
      case Query.And a -> bool("filter", a.queries(), scoped);
      case Query.Or o -> o.queries().isEmpty() ? obj("match_none", JSON.createObjectNode()) : or(o.queries(), scoped);
      case Query.AndNot n -> {
        ObjectNode b = JSON.createObjectNode();
        b.putArray("filter").add(toDsl(n.positive(), scoped));
        b.putArray("must_not").add(toDsl(n.negative(), scoped));
        yield obj("bool", b);
      }
      case Query.Collection c -> term("collections", c.uri());
      case Query.Documents d -> {
        ObjectNode t = JSON.createObjectNode();
        ArrayNode uris = t.putArray("uri");
        d.uris().forEach(uris::add);
        yield obj("terms", t);
      }
    };
  }

  private static ObjectNode bool(String clause, List<Query> queries, boolean scoped) {
    if (queries.isEmpty()) return obj("match_all", JSON.createObjectNode());
    ObjectNode b = JSON.createObjectNode();
    ArrayNode arr = b.putArray(clause);
    queries.forEach(c -> arr.add(toDsl(c, scoped)));
    return obj("bool", b);
  }

  private static ObjectNode or(List<Query> queries, boolean scoped) {
    ObjectNode b = JSON.createObjectNode();
    ArrayNode arr = b.putArray("should");
    queries.forEach(c -> arr.add(toDsl(c, scoped)));
    b.put("minimum_should_match", 1);
    return obj("bool", b);
  }

  private static ObjectNode value(Query.Value v, boolean scoped) {
    ArrayNode alternatives = JSON.createArrayNode();
    alternatives.add(stringAlternative(v, v.json() ? "s" : "x"));
    if (v.json()) {
      List<String> numbers = Terms.numberKeys(v.texts());
      if (!numbers.isEmpty()) {
        ArrayNode f = JSON.createArrayNode();
        f.add(term("leaves.t", "n"));
        ObjectNode t = JSON.createObjectNode();
        ArrayNode nums = t.putArray("leaves.num");
        numbers.forEach(n -> nums.add(SearchIndex.term(n)));
        f.add(obj("terms", t));
        alternatives.add(filterBool(f));
      }
      List<Boolean> booleans = Terms.booleans(v.texts());
      if (!booleans.isEmpty()) {
        ArrayNode f = JSON.createArrayNode();
        f.add(term("leaves.t", "b"));
        ObjectNode t = JSON.createObjectNode();
        ArrayNode vals = t.putArray("leaves.raw");
        booleans.stream().distinct().forEach(b -> vals.add(b.toString()));
        f.add(obj("terms", t));
        alternatives.add(filterBool(f));
      }
    }
    return nested(v.name(), scoped, alternatives);
  }

  private static ObjectNode stringAlternative(Query.Value v, String type) {
    ArrayNode f = JSON.createArrayNode();
    f.add(term("leaves.t", type));
    ObjectNode exact = JSON.createObjectNode();
    ArrayNode keys = exact.putArray("leaves.lc");
    ArrayNode anyOf = JSON.createArrayNode();
    for (String text : v.texts()) {
      String key = Terms.valueKey(text);
      if (v.wildcarded() && Terms.hasWildcard(key)) {
        ObjectNode w = JSON.createObjectNode();
        w.putObject("leaves.lc").put("value", key);
        anyOf.add(obj("wildcard", w));
      } else {
        keys.add(SearchIndex.term(key));
      }
    }
    anyOf.add(obj("terms", exact));
    ObjectNode b = JSON.createObjectNode();
    b.set("should", anyOf);
    b.put("minimum_should_match", 1);
    f.add(obj("bool", b));
    return filterBool(f);
  }

  private static ObjectNode range(Query.Range r, boolean scoped) {
    ArrayNode perReference = JSON.createArrayNode();
    for (IndexReference ref : r.references()) {
      ArrayNode f = JSON.createArrayNode();
      f.add(term("leaves.n", ref.name()));
      if (ref.kind() == IndexReference.Kind.ELEMENT) {
        f.add(term("leaves.t", "x"));
      } else {
        ObjectNode t = JSON.createObjectNode();
        t.putArray("leaves.t").add("s").add("n").add("b");
        f.add(obj("terms", t));
      }
      IndexReference.Comparison cmp = ref.comparison();
      ObjectNode t = JSON.createObjectNode();
      if (cmp == IndexReference.Comparison.NUMERIC) {
        ArrayNode nums = t.putArray("leaves.num");
        Terms.numberKeys(r.values()).forEach(n -> nums.add(SearchIndex.term(n)));
      } else {
        String field = switch (cmp) {
          case CASE_AND_DIACRITIC_INSENSITIVE -> "leaves.s1";
          case CASE_INSENSITIVE -> "leaves.lower";
          default -> "leaves.raw";
        };
        ArrayNode keys = t.putArray(field);
        r.values().forEach(v -> keys.add(SearchIndex.term(Terms.rangeKey(cmp, v))));
      }
      f.add(obj("terms", t));
      perReference.add(filterBool(f));
    }
    return nested(null, scoped, perReference);
  }

  /** One leaf must have the given name (when not null), be in scope, and satisfy any of the alternatives. */
  private static ObjectNode nested(String name, boolean scoped, ArrayNode alternatives) {
    ArrayNode f = JSON.createArrayNode();
    if (name != null) f.add(term("leaves.n", name));
    if (scoped) {
      ObjectNode t = JSON.createObjectNode();
      t.put("leaves.i", true);
      f.add(obj("term", t));
    }
    ObjectNode any = JSON.createObjectNode();
    any.set("should", alternatives);
    any.put("minimum_should_match", 1);
    f.add(obj("bool", any));
    ObjectNode n = JSON.createObjectNode();
    n.put("path", "leaves");
    n.set("query", filterBool(f));
    return obj("nested", n);
  }

  private static ObjectNode filterBool(ArrayNode filters) {
    ObjectNode b = JSON.createObjectNode();
    b.set("filter", filters);
    return obj("bool", b);
  }

  private static ObjectNode term(String field, String value) {
    ObjectNode t = JSON.createObjectNode();
    t.put(field, value);
    return obj("term", t);
  }

  static ObjectNode obj(String key, JsonNode value) {
    ObjectNode o = JSON.createObjectNode();
    o.set(key, value);
    return o;
  }
}
