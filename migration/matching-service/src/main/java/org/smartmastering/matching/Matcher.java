package org.smartmastering.matching;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.smartmastering.matching.algorithms.AlgorithmRegistry;
import org.smartmastering.matching.algorithms.MatchAlgorithm;
import org.smartmastering.matching.algorithms.StandardReductionAlgorithm;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.Xml;
import org.smartmastering.matching.options.MatchOptions;
import org.smartmastering.matching.options.MatchOptionsService;
import org.smartmastering.matching.options.PropertyHelper;
import org.smartmastering.matching.query.Query;
import org.smartmastering.matching.query.QueryEvaluator;
import org.smartmastering.matching.search.SearchIndex;
import org.smartmastering.matching.store.BlockStore;
import org.smartmastering.matching.store.DocumentStore;
import org.smartmastering.matching.store.Telemetry;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;

/**
 * Port of matcher.xqy (the find-document-matches-* functions) and matcher-impl/matcher-impl.xqy.
 *
 * The flow is unchanged: compile the options into weighted queries, derive the combinations of queries that can
 * reach the lowest threshold (the match query), count and page the candidates in the index, then score every
 * candidate on the page by re-evaluating each weighted query against the stored document.
 */
@Service
public class Matcher {
  public static final String CONTENT_COLL = "mdm-content";

  private final SearchIndex searchIndex;
  private final DocumentStore documents;
  private final BlockStore blocks;
  private final Telemetry telemetry;
  private final AlgorithmRegistry algorithms;
  private final MatchOptionsService optionsService;

  public Matcher(SearchIndex searchIndex, DocumentStore documents, BlockStore blocks, Telemetry telemetry,
                 AlgorithmRegistry algorithms, MatchOptionsService optionsService) {
    this.searchIndex = searchIndex;
    this.documents = documents;
    this.blocks = blocks;
    this.telemetry = telemetry;
    this.algorithms = algorithms;
    this.optionsService = optionsService;
  }

  /** Anything with a weight; lets the threshold-combination logic be exercised without real queries. */
  public interface Weighted {
    /** NaN stands for "no weight". */
    double weight();
  }

  /** One entry of the compiled "queries" list in match-impl:compile-match-options. */
  record QueryMap(String type, String propertyName, double weight, String name, Element score,
                  MatchAlgorithm algorithm) implements Weighted {}

  record CompiledOptions(PropertyHelper helper, boolean json, List<QueryMap> queries, List<Element> orderedThresholds,
                         List<List<QueryMap>> minimumThresholdCombinations, List<String> contentCollections) {}

  // ------------------------------------------------------------------ matcher.xqy

  /** matcher:find-document-matches-by-options-name($document, $options-name) */
  public MatchResults findDocumentMatchesByOptionsName(ContentDocument document, String optionsName) {
    return findDocumentMatchesByOptionsName(document, optionsName, false);
  }

  /** matcher:find-document-matches-by-options-name($document, $options-name, $include-matches, cts:true-query()) */
  public MatchResults findDocumentMatchesByOptionsName(ContentDocument document, String optionsName,
                                                       boolean includeMatches) {
    Element options = optionsService.getOptionsAsXml(optionsName)
        .orElseThrow(() -> new IllegalArgumentException("No match options named " + optionsName));
    return findDocumentMatchesByOptions(document, MatchOptions.ofXml(options), includeMatches);
  }

  /** matcher:find-document-matches-by-options($document, $options, $include-matches, cts:true-query()) */
  public MatchResults findDocumentMatchesByOptions(ContentDocument document, MatchOptions options,
                                                   boolean includeMatches) {
    return findDocumentMatchesByOptions(document, options, 1, options.maxScan().orElse(200), includeMatches);
  }

  /**
   * matcher:find-document-matches-by-options($document, $options, $start, $page-length, $include-matches,
   * cts:true-query()). The minimum threshold is the lowest threshold in the options.
   */
  public MatchResults findDocumentMatchesByOptions(ContentDocument document, MatchOptions options, int start,
                                                   int pageLength, boolean includeMatches) {
    double minimumThreshold = options.minimumThreshold()
        .orElseThrow(() -> new IllegalArgumentException("Match options must define at least one threshold"));
    return findDocumentMatchesByOptions(document, options, start, pageLength, minimumThreshold, includeMatches);
  }

  // ------------------------------------------------------------------ matcher-impl.xqy

  /** match-impl:find-document-matches-by-options (without lock-on-search and with a cts:true-query filter). */
  public MatchResults findDocumentMatchesByOptions(ContentDocument document, MatchOptions options, int start,
                                                   int pageLength, double minimumThreshold, boolean includeMatches) {
    telemetry.increment();
    if (document == null) {
      return new MatchResults(0, pageLength, start, null, List.of());
    }
    CompiledOptions compiled = compileMatchOptions(options.xml(), document.isJson(), minimumThreshold);
    Map<String, List<String>> valuesByName = valuesByName(document, compiled);
    Map<QueryMap, List<Query>> cachedQueries = new IdentityHashMap<>();

    Set<Query> combinationQueries = new LinkedHashSet<>();
    long[] budget = new long[2];
    for (List<QueryMap> combination : compiled.minimumThresholdCombinations()) {
      List<Query> queries = new ArrayList<>();
      for (QueryMap qm : combination) queries.addAll(queryMapToQuery(qm, valuesByName, cachedQueries, compiled));
      if (queries.isEmpty()) continue;
      if (!combinationQueries.add(queries.size() > 1 ? new Query.And(queries) : queries.get(0))) continue;
      spend(queries, budget);
    }

    List<String> excludedUris = new ArrayList<>();
    if (document.uri() != null) {
      excludedUris.add(document.uri());
      excludedUris.addAll(blocks.getBlocks(document.uri()));
    }
    List<Query> base = new ArrayList<>();
    compiled.contentCollections().forEach(c -> base.add(new Query.Collection(c)));
    base.add(new Query.Or(new ArrayList<>(combinationQueries)));
    Query matchBaseQuery = new Query.And(base);
    Query matchQuery = excludedUris.isEmpty()
        ? matchBaseQuery
        : new Query.AndNot(matchBaseQuery, new Query.Documents(excludedUris));

    long estimate = searchIndex.count(matchQuery, true);
    List<MatchResults.Result> results = List.of();
    if (estimate > 0) {
      List<Query> boostQueries = buildBoostQuery(document, valuesByName, compiled, cachedQueries);
      results = search(matchQuery, boostQueries, minimumThreshold, start, pageLength, compiled, includeMatches);
    }
    return new MatchResults(estimate, pageLength, start, matchQuery, results);
  }

  /** Adds the values of the queries to budget {values, characters}; rejects a query that grows past the limits. */
  private static void spend(List<Query> queries, long[] budget) {
    for (Query q : queries) {
      for (Query leaf : Query.leaves(q)) {
        List<String> texts = leaf instanceof Query.Value v ? v.texts() : ((Query.Range) leaf).values();
        int copies = leaf instanceof Query.Range r ? r.references().size() : 1;
        budget[0] += (long) texts.size() * copies;
        for (String text : texts) budget[1] += (long) text.length() * copies;
      }
      if (budget[0] > MAX_MATCH_QUERY_TERMS || budget[1] > MAX_MATCH_QUERY_CHARS) {
        throw new IllegalArgumentException("The match query for this document and these options has more than "
            + MAX_MATCH_QUERY_TERMS + " values or " + MAX_MATCH_QUERY_CHARS + " characters of values");
      }
    }
  }

  /** match-impl:compile-match-options */
  CompiledOptions compileMatchOptions(Element options, boolean documentIsJson, double minimumThreshold) {
    Element dataFormat = Xml.child(options, "data-format");
    boolean json = dataFormat == null ? documentIsJson : "json".equals(dataFormat.getTextContent().strip());
    PropertyHelper helper = new PropertyHelper(options, json);
    Element scoring = Xml.child(options, "scoring");
    Map<String, MatchAlgorithm> algorithmMap = algorithms.buildAlgorithmsMap(options);

    List<QueryMap> queries = new ArrayList<>();
    for (Element score : Xml.children(scoring)) {
      String type = score.getLocalName();
      if (!type.equals("add") && !type.equals("expand")) continue;
      String propertyName = score.getAttribute("property-name");
      if (!helper.hasQuery(propertyName)) continue;
      MatchAlgorithm algorithm = null;
      if (type.equals("expand")) {
        algorithm = algorithmMap.get(score.getAttribute("algorithm-ref"));
        if (algorithm == null) {
          throw new IllegalArgumentException("scoring/expand for property " + propertyName
              + " refers to algorithm '" + score.getAttribute("algorithm-ref") + "', which is not available in this service");
        }
      }
      queries.add(new QueryMap(type, propertyName, MatchOptions.parseNumber(Xml.attr(score, "weight")),
          helper.name(propertyName), score, algorithm));
    }
    // "order by $weight descending"; List.sort is stable, so equal weights keep document order.
    queries.sort(Comparator.comparingDouble(QueryMap::weight).reversed());
    List<QueryMap> nonReduce = new ArrayList<>(queries);
    for (Element reduce : Xml.children(scoring, "reduce")) {
      String reference = reduce.getAttribute("algorithm-ref");
      if (AlgorithmRegistry.isCustomModule(options, reference)) {
        throw new IllegalArgumentException("scoring/reduce refers to algorithm '" + reference
            + "', a custom module that is not available in this service");
      }
      MatchAlgorithm algorithm = algorithmMap.get(reference);
      // Checked here, not when the boost query is built, so the answer does not depend on there being candidates.
      for (Element property : Xml.children(Xml.child(reduce, "all-match"), "property")) {
        helper.hasQuery(property.getTextContent());
      }
      queries.add(new QueryMap("reduce", null, MatchOptions.parseNumber(Xml.attr(reduce, "weight")), null, reduce,
          algorithm));
    }

    List<Element> orderedThresholds = new ArrayList<>(Xml.children(Xml.child(options, "thresholds"), "threshold"));
    orderedThresholds.sort(
        Comparator.comparingDouble((Element t) -> MatchOptions.parseNumber(Xml.attr(t, "above"))).reversed());

    return new CompiledOptions(helper, json, queries, orderedThresholds,
        minimumThresholdCombinations(nonReduce, minimumThreshold), contentCollections(options));
  }

  /** coll:content-collections: the configured content collections, mdm-content by default, none for @none. */
  static List<String> contentCollections(Element options) {
    List<Element> content = Xml.children(Xml.child(options, "collections"), "content");
    if (content.stream().anyMatch(c -> c.hasAttribute("none"))) return List.of();
    List<String> names = content.stream().map(Element::getTextContent).filter(s -> !s.isEmpty()).toList();
    return names.isEmpty() ? List.of(CONTENT_COLL) : names;
  }

  /** match-impl:values-by-qname */
  private static Map<String, List<String>> valuesByName(ContentDocument document, CompiledOptions compiled) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (QueryMap qm : compiled.queries()) {
      if (qm.name() == null || out.containsKey(qm.name())) continue;
      List<String> values = document.values(qm.name());
      if (!values.isEmpty()) out.put(qm.name(), values);
    }
    return out;
  }

  /** match-impl:query-map-to-query; a query map can yield several queries (one per value for some algorithms). */
  private static List<Query> queryMapToQuery(QueryMap qm, Map<String, List<String>> valuesByName,
                                             Map<QueryMap, List<Query>> cachedQueries, CompiledOptions compiled) {
    return cachedQueries.computeIfAbsent(qm, k -> {
      List<String> values = valuesByName.get(qm.name());
      if (values == null) return List.of();
      if (qm.type().equals("add")) {
        return List.of(compiled.helper().toQuery(qm.propertyName(), values, qm.weight()));
      }
      return qm.algorithm().expand(values, qm.score(), compiled.helper());
    });
  }

  /** match-impl:build-boost-query: the members of the boosting or-query. */
  private static List<Query> buildBoostQuery(ContentDocument document, Map<String, List<String>> valuesByName,
                                             CompiledOptions compiled, Map<QueryMap, List<Query>> cachedQueries) {
    List<Query> out = new ArrayList<>();
    for (QueryMap qm : compiled.queries()) {
      if (qm.type().equals("reduce")) {
        if (qm.algorithm() != null) {
          out.addAll(qm.algorithm().reduce(document, qm.score(), compiled.helper()));
        } else {
          out.add(StandardReductionAlgorithm.standardReductionQuery(document, qm.score(), compiled.helper()));
        }
      } else {
        out.addAll(queryMapToQuery(qm, valuesByName, cachedQueries, compiled));
      }
    }
    return out;
  }

  /** match-impl:search */
  private List<MatchResults.Result> search(Query matchQuery, List<Query> boostQueries, double minThreshold,
                                           int start, int pageLength, CompiledOptions compiled,
                                           boolean includeMatches) {
    // [fn:position() = $start to $start + $page-length - 1]; positions below 1 select nothing.
    int first = Math.max(start, 1);
    long size = Math.min((long) start + pageLength - first, Integer.MAX_VALUE);
    // The ranking queries are only sent when a page is requested.
    if (size > 0) spend(boostQueries, new long[2]);
    List<String> uris = searchIndex.search(matchQuery, boostQueries, true, first - 1, (int) Math.max(size, 0));
    Query walkQuery = new Query.Or(boostQueries);
    List<MatchResults.Result> out = new ArrayList<>();
    int position = 0;
    for (String uri : uris) {
      position++;
      ContentDocument result = documents.document(uri).orElse(null);
      if (result == null) continue;
      double score = 0;
      for (Query boost : boostQueries) {
        // cts:contains($result, .) is evaluated on the whole document, without the instance wrapper.
        if (!QueryEvaluator.contains(result, boost, false)) continue;
        for (double weight : Query.weights(boost)) score += weight;
      }
      if (!(score >= minThreshold)) continue;
      String threshold = "";
      String action = "";
      for (Element t : compiled.orderedThresholds()) {
        if (score >= MatchOptions.parseNumber(Xml.attr(t, "above"))) {
          threshold = t.getAttribute("label");
          Element actionElement = Xml.child(t, "action");
          action = actionElement != null ? actionElement.getTextContent() : t.getAttribute("action");
          break;
        }
      }
      List<String> matches = includeMatches ? QueryEvaluator.walk(result, walkQuery, true) : null;
      out.add(new MatchResults.Result(uri, start + position - 1, score, threshold, action, matches));
    }
    return out;
  }

  /** match-impl:minimum-threshold-combinations */
  static <T extends Weighted> List<List<T>> minimumThresholdCombinations(List<T> queryResults, double threshold) {
    List<List<T>> out = new ArrayList<>();
    List<T> below = new ArrayList<>();
    for (T q : queryResults) {
      if (q.weight() >= threshold) out.add(List.of(q));
      else if (q.weight() < threshold) below.add(q);
    }
    // The enumeration recurses once per rule in a combination.
    if (below.size() > MAX_RULES_BELOW_THRESHOLD) {
      throw new IllegalArgumentException("Match options have more than " + MAX_RULES_BELOW_THRESHOLD
          + " scoring rules below the lowest threshold");
    }
    filterForRequiredQueries(below, 0, threshold, List.of(), out, new int[] {MAX_COMBINATION_STEPS});
    return out;
  }

  /**
   * match-impl:filter-for-required-queries: the combinations of queries, each below the threshold on its own,
   * whose weights add up to at least the threshold.
   *
   * @param remainingQueries queries ordered by weight, descending
   */
  public static <T extends Weighted> List<List<T>> filterForRequiredQueries(List<T> remainingQueries,
                                                                           double combinedWeight, double threshold,
                                                                           List<T> accumulatedQueries) {
    List<List<T>> out = new ArrayList<>();
    filterForRequiredQueries(remainingQueries, combinedWeight, threshold, accumulatedQueries, out,
        new int[] {MAX_COMBINATION_STEPS});
    return out;
  }

  /**
   * The search is exponential in the number of rules below the threshold. The XQuery has no bound; here options
   * that need more than this many steps are rejected rather than left to occupy a CPU.
   */
  static final int MAX_COMBINATION_STEPS = 1_000_000;

  /** Each combination becomes a clause of the match query, so their number bounds the size of that query. */
  static final int MAX_COMBINATIONS = 10_000;

  static final int MAX_RULES_BELOW_THRESHOLD = 1_000;

  /** Values repeat in every combination that uses their rule, so the match query is bounded as a whole. */
  static final int MAX_MATCH_QUERY_TERMS = 200_000;

  static final long MAX_MATCH_QUERY_CHARS = 16L * 1024 * 1024;

  private static double weightOf(Weighted q) {
    return Double.isNaN(q.weight()) ? 1 : q.weight();
  }

  private static <T extends Weighted> void filterForRequiredQueries(List<T> remainingQueries, double combinedWeight,
                                                                    double threshold, List<T> accumulatedQueries,
                                                                    List<List<T>> out, int[] stepsLeft) {
    if (--stepsLeft[0] < 0) {
      throw new IllegalArgumentException("Match options have too many scoring rules below the lowest threshold:"
          + " the combinations that can reach it could not be enumerated within " + MAX_COMBINATION_STEPS + " steps");
    }
    if (threshold == 0 || combinedWeight >= threshold) {
      if (!accumulatedQueries.isEmpty()) {
        if (out.size() >= MAX_COMBINATIONS) {
          throw new IllegalArgumentException("Match options have too many scoring rules below the lowest threshold:"
              + " more than " + MAX_COMBINATIONS + " combinations of them reach it");
        }
        out.add(accumulatedQueries);
      }
      return;
    }
    // Weights here are positive or NaN (counted as 1), so a branch that cannot reach the threshold with every
    // remaining query yields nothing and is skipped. This does not change the combinations found.
    double reachable = combinedWeight;
    boolean prunable = true;
    for (T q : remainingQueries) {
      double w = weightOf(q);
      if (!(w >= 0)) prunable = false;
      reachable += w;
    }
    if (prunable && reachable < threshold) return;
    for (int pos = 0; pos < remainingQueries.size(); pos++) {
      T query = remainingQueries.get(pos);
      double queryWeight = weightOf(query);
      List<T> accumulated = new ArrayList<>(accumulatedQueries);
      accumulated.add(query);
      filterForRequiredQueries(remainingQueries.subList(pos + 1, remainingQueries.size()),
          combinedWeight + queryWeight, threshold, accumulated, out, stepsLeft);
    }
  }
}
