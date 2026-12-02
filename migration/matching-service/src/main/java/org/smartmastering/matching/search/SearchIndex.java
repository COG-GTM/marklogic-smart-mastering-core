package org.smartmastering.matching.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.content.ContentDocument.Leaf;
import org.smartmastering.matching.query.Query;
import org.smartmastering.matching.query.Terms;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * OpenSearch replacement for the MarkLogic universal index as the matcher uses it: xdmp:estimate (count) and
 * cts:search(..., ("unfiltered", "score-simple")) (ranked, paged candidate URIs).
 */
@Component
public class SearchIndex {
  private static final ObjectMapper JSON = new ObjectMapper();
  /**
   * Lucene rejects terms above 32766 bytes, so a longer comparison key is replaced by its SHA-256 digest, both
   * when indexing and when querying. Equality still works; wildcard patterns never match such values.
   */
  private static final int MAX_TERM_CHARS = 8000;

  public static String term(String key) {
    if (key == null || key.length() <= MAX_TERM_CHARS) return key;
    try {
      return "sha256:" + HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

  private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
  private final String baseUrl;
  private final String index;

  public SearchIndex(@Value("${matching.opensearch.url}") String baseUrl,
                     @Value("${matching.opensearch.index}") String index) {
    this.baseUrl = baseUrl.replaceAll("/+$", "");
    this.index = index;
  }

  /**
   * Checked on every call rather than cached: if the index is dropped while the service runs, OpenSearch would
   * auto-create it on the next write without the nested mapping the queries need.
   */
  private void ensureIndex() {
    {
      int status = send("HEAD", "/" + index, null, true).statusCode();
      if (status != 200 && status != 404) {
        throw new IllegalStateException("OpenSearch is not ready (HTTP " + status + " for index " + index + ")");
      }
      if (status == 404) {
        ObjectNode leafProps = JSON.createObjectNode();
        for (String f : List.of("n", "t", "raw", "lc", "lower", "s1", "num")) {
          leafProps.putObject(f).put("type", "keyword");
        }
        leafProps.putObject("i").put("type", "boolean");
        ObjectNode props = JSON.createObjectNode();
        props.putObject("uri").put("type", "keyword");
        props.putObject("collections").put("type", "keyword");
        ObjectNode leaves = props.putObject("leaves");
        leaves.put("type", "nested");
        leaves.set("properties", leafProps);
        ObjectNode body = JSON.createObjectNode();
        ObjectNode mappings = body.putObject("mappings");
        mappings.put("dynamic", "strict");
        mappings.set("properties", props);
        body.putObject("settings").putObject("index").put("mapping.nested_objects.limit", 100000);
        HttpResponse<String> r = send("PUT", "/" + index, body, true);
        if (r.statusCode() >= 300 && !r.body().contains("resource_already_exists_exception")) {
          throw new IllegalStateException("Could not create OpenSearch index: " + r.body());
        }
      }
    }
  }

  public void index(ContentDocument doc, Collection<String> collections) {
    ensureIndex();
    ObjectNode body = JSON.createObjectNode();
    body.put("uri", doc.uri());
    ArrayNode colls = body.putArray("collections");
    collections.forEach(colls::add);
    ArrayNode leaves = body.putArray("leaves");
    for (Leaf l : doc.leaves()) {
      ObjectNode o = leaves.addObject();
      o.put("n", l.name());
      o.put("t", String.valueOf(l.type()));
      o.put("i", l.inInstance());
      o.put("raw", term(l.text()));
      o.put("lc", term(Terms.valueKey(l.text())));
      o.put("lower", term(Terms.lowerKey(l.text())));
      o.put("s1", term(Terms.s1Key(l.text())));
      String n = l.type() == 'b' ? null : Terms.numberKey(l.text());
      if (n != null) o.put("num", term(n));
    }
    // refresh=true makes the document searchable before the call returns, as a MarkLogic commit does.
    send("PUT", "/" + index + "/_doc/" + id(doc.uri()) + "?refresh=true", body, false);
  }

  public void delete(String uri) {
    ensureIndex();
    HttpResponse<String> r = send("DELETE", "/" + index + "/_doc/" + id(uri) + "?refresh=true", null, true);
    if (r.statusCode() >= 300 && r.statusCode() != 404) {
      throw new IllegalStateException("OpenSearch delete failed: " + r.body());
    }
  }

  /** xdmp:estimate(cts:search(fn:collection(), $query, "unfiltered")) */
  public long count(Query query, boolean scoped) {
    ensureIndex();
    ObjectNode body = JSON.createObjectNode();
    body.set("query", OpenSearchQueryBuilder.toDsl(query, scoped));
    return complete(json(send("POST", "/" + index + "/_count", body, false))).path("count").asLong();
  }

  /**
   * cts:search(fn:collection(), cts:boost-query($match, $boost), ("unfiltered", "score-simple"))[$from + 1 to
   * $from + $size]. Documents must satisfy match; they are ordered by the summed weights of the boost queries
   * they satisfy, then by URI.
   */
  public List<String> search(Query match, List<Query> boostQueries, boolean scoped, int from, int size) {
    ensureIndex();
    if (size <= 0) return List.of();
    ArrayNode functions = JSON.createArrayNode();
    // Keeps function_score from falling back to its default score of 1 for documents that hit no function.
    functions.addObject().put("weight", 0.000001).set("filter", OpenSearchQueryBuilder.obj("match_all", JSON.createObjectNode()));
    for (Query boost : boostQueries) {
      double weight = Query.weights(boost).stream().mapToDouble(Double::doubleValue).sum();
      if (Double.isNaN(weight) || weight == 0) continue;
      ObjectNode f = functions.addObject();
      ObjectNode dsl = OpenSearchQueryBuilder.toDsl(boost, scoped);
      if (weight > 0) {
        f.set("filter", dsl);
      } else {
        // OpenSearch scores cannot be negative: reward the documents that do not match instead.
        ObjectNode not = JSON.createObjectNode();
        not.putArray("must_not").add(dsl);
        f.set("filter", OpenSearchQueryBuilder.obj("bool", not));
      }
      f.put("weight", Math.abs(weight));
    }
    ObjectNode fs = JSON.createObjectNode();
    fs.set("query", OpenSearchQueryBuilder.toDsl(Query.stripWeights(match), scoped));
    fs.set("functions", functions);
    fs.put("score_mode", "sum");
    fs.put("boost_mode", "replace");
    ObjectNode body = JSON.createObjectNode();
    body.set("query", OpenSearchQueryBuilder.obj("function_score", fs));
    ArrayNode sort = body.putArray("sort");
    sort.addObject().put("_score", "desc");
    sort.addObject().put("uri", "asc");
    body.put("from", from);
    body.put("size", size);
    body.putArray("_source").add("uri");
    List<String> uris = new ArrayList<>();
    for (JsonNode hit : complete(json(send("POST", "/" + index + "/_search", body, false))).path("hits").path("hits")) {
      uris.add(hit.path("_source").path("uri").asText());
    }
    return uris;
  }

  /** A count or page computed from only some shards would be reported as if it were the whole answer. */
  private static JsonNode complete(JsonNode response) {
    if (response.path("timed_out").asBoolean() || response.path("_shards").path("failed").asInt() > 0) {
      throw new IllegalStateException("OpenSearch returned a partial result: " + response.path("_shards"));
    }
    return response;
  }

  private static String id(String uri) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(uri.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static JsonNode json(HttpResponse<String> r) {
    try {
      return JSON.readTree(r.body());
    } catch (Exception e) {
      throw new IllegalStateException("Unreadable OpenSearch response", e);
    }
  }

  private HttpResponse<String> send(String method, String path, JsonNode body, boolean allowErrors) {
    try {
      HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(REQUEST_TIMEOUT);
      if (body == null) {
        b.method(method, HttpRequest.BodyPublishers.noBody());
      } else {
        b.header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
      }
      HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
      if (!allowErrors && r.statusCode() >= 300) {
        throw new IllegalStateException("OpenSearch " + method + " " + path + " failed (" + r.statusCode() + "): " + r.body());
      }
      return r;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (java.io.IOException e) {
      throw new IllegalStateException("OpenSearch is unreachable at " + baseUrl, e);
    }
  }
}
