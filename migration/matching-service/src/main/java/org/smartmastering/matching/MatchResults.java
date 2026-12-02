package org.smartmastering.matching;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import org.smartmastering.matching.query.IndexReference;
import org.smartmastering.matching.query.Query;

/**
 * The &lt;results&gt; element built by match-impl:find-document-matches-by-options.
 *
 * @param matchQuery the query a document had to satisfy to be counted in total; null when there was no source
 *                   document
 */
public record MatchResults(long total, int pageLength, int start, Query matchQuery, List<Result> results) {
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * A &lt;result&gt; element.
   *
   * @param matches paths of the matched nodes, or null when matches were not requested
   */
  public record Result(String uri, int index, double score, String threshold, String action, List<String> matches) {
    /** The score attribute as XQuery serializes an xs:double: 75, not 75.0. */
    public String scoreString() {
      if (Double.isNaN(score) || Double.isInfinite(score)) return String.valueOf(score);
      String s = BigDecimal.valueOf(score).stripTrailingZeros().toPlainString();
      return s.equals("-0") ? "0" : s;
    }
  }

  /**
   * match-impl:results-to-json. Attributes become string properties and result / match are arrays, as with the
   * json:config("custom") settings in match-impl:_results-json-config. The serialized match-query is this
   * service's own rendering of the query, not MarkLogic's cts:query JSON.
   */
  public ObjectNode toJson() {
    ObjectNode results = JSON.createObjectNode();
    results.put("total", String.valueOf(total));
    results.put("page-length", String.valueOf(pageLength));
    results.put("start", String.valueOf(start));
    if (matchQuery != null) results.set("match-query", queryToJson(matchQuery));
    if (!this.results.isEmpty()) {
      ArrayNode arr = results.putArray("result");
      for (Result r : this.results) {
        ObjectNode o = arr.addObject();
        o.put("uri", r.uri());
        o.put("index", String.valueOf(r.index()));
        o.put("score", r.scoreString());
        o.put("threshold", r.threshold());
        o.put("action", r.action());
        if (r.matches() != null) {
          if (r.matches().isEmpty()) {
            o.putNull("matches");
          } else {
            ArrayNode m = o.putObject("matches").putArray("match");
            r.matches().forEach(m::add);
          }
        }
      }
    }
    ObjectNode out = JSON.createObjectNode();
    out.set("results", results);
    return out;
  }

  private static void putWeight(ObjectNode o, double weight) {
    if (weight == Math.rint(weight) && Math.abs(weight) < 1e15) o.put("weight", (long) weight);
    else o.put("weight", weight);
  }

  static ObjectNode queryToJson(Query q) {
    ObjectNode out = JSON.createObjectNode();
    switch (q) {
      case Query.Value v -> {
        ObjectNode o = out.putObject(v.json() ? "json-property-value-query" : "element-value-query");
        String local = v.name().substring(v.name().indexOf('}') + 1);
        String ns = v.name().substring(1, v.name().indexOf('}'));
        if (v.json()) {
          o.putArray("property").add(local);
        } else {
          o.putArray("element").add(local);
          if (!ns.isEmpty()) o.put("namespace", ns);
        }
        ArrayNode text = o.putArray("text");
        v.texts().forEach(text::add);
        ArrayNode option = o.putArray("option").add("case-insensitive");
        if (v.wildcarded()) option.add("wildcarded");
        if (v.weight() != 1) putWeight(o, v.weight());
      }
      case Query.Range r -> {
        ObjectNode o = out.putObject("range-query");
        ArrayNode refs = o.putArray("reference");
        for (IndexReference ref : r.references()) {
          ObjectNode ro = refs.addObject();
          ro.put("kind", ref.kind() == IndexReference.Kind.ELEMENT ? "element-reference" : "json-property-reference");
          if (ref.kind() == IndexReference.Kind.ELEMENT) ro.put("namespace", ref.namespace());
          ro.put("localname", ref.localname());
          ro.put("scalar-type", ref.scalarType());
          if (ref.collation() != null) ro.put("collation", ref.collation());
        }
        o.put("operator", "=");
        ArrayNode values = o.putArray("value");
        r.values().forEach(values::add);
        if (r.weight() != 1) putWeight(o, r.weight());
      }
      case Query.And a -> {
        ArrayNode arr = out.putObject("and-query").putArray("queries");
        a.queries().forEach(c -> arr.add(queryToJson(c)));
      }
      case Query.Or o -> {
        ArrayNode arr = out.putObject("or-query").putArray("queries");
        o.queries().forEach(c -> arr.add(queryToJson(c)));
      }
      case Query.AndNot n -> {
        ObjectNode o = out.putObject("and-not-query");
        o.set("positive-query", queryToJson(n.positive()));
        o.set("negative-query", queryToJson(n.negative()));
      }
      case Query.Collection c -> out.putObject("collection-query").putArray("uri").add(c.uri());
      case Query.Documents d -> {
        ArrayNode arr = out.putObject("document-query").putArray("uri");
        d.uris().forEach(arr::add);
      }
    }
    return out;
  }
}
