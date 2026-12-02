package schemadiscovery.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import schemadiscovery.contract.DataDictionary;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.OpenSearchClient;

@RestController
@RequestMapping("/api")
public class EntityController {

  /** Full-text hits are joined to PostgreSQL by id, so at most this many are considered per query. */
  static final int FULL_TEXT_HIT_LIMIT = 1000;

  private static final Pattern FILTER = Pattern.compile("([a-z][a-z0-9_]*)(>=|<=|:)(.*)", Pattern.DOTALL);
  private static final ObjectMapper JSON = new ObjectMapper()
      .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
      .setNodeFactory(com.fasterxml.jackson.databind.node.JsonNodeFactory.withExactBigDecimals(true));

  private final Catalog catalog;
  private final JdbcTemplate jdbc;
  private final OpenSearchClient openSearch;

  public EntityController(Catalog catalog, JdbcTemplate jdbc, OpenSearchClient openSearch) {
    this.catalog = catalog;
    this.jdbc = jdbc;
    this.openSearch = openSearch;
  }

  public record EntitySummary(String entity, String corpus, boolean synthetic, String description,
                              String schema, String dictionary, String records) {}

  public record LoadStatus(long documents, long loaded, long rejected, Map<String, Long> rejectsByField) {}

  public record DictionaryResponse(DataDictionary.Dictionary dictionary, LoadStatus load) {}

  public record Hit(@Schema(nullable = true) Double score, Map<String, List<String>> highlights, Map<String, Object> record) {}

  public record SearchResponse(String entity, @Schema(nullable = true) String q, List<String> filters, long total, int offset, int limit,
                               boolean fullTextHitsCapped, List<Hit> items) {}

  public record RejectRow(String docId, String docUri, String entity, String reasonCode,
                          @Schema(nullable = true) String field, @Schema(nullable = true) String sourcePath,
                          @Schema(nullable = true) String offendingValue, String detail) {}

  @GetMapping("/entities")
  @Operation(summary = "List the entities and where to find their contract")
  public List<EntitySummary> entities() {
    List<EntitySummary> out = new ArrayList<>();
    catalog.entries().forEach((name, e) -> out.add(new EntitySummary(name, e.dictionary().corpus(),
        e.dictionary().synthetic(), e.entity().description(), "/api/entities/" + name + "/schema",
        "/api/entities/" + name + "/dictionary", "/api/entities/" + name + "/records")));
    return out;
  }

  @GetMapping(value = "/entities/{entity}/schema", produces = "application/schema+json")
  @Operation(summary = "Generated JSON Schema (2020-12) of one record of this entity")
  public JsonNode schema(@PathVariable String entity) {
    return catalog.get(entity).schema();
  }

  @GetMapping(value = "/entities/{entity}/dictionary", produces = MediaType.APPLICATION_JSON_VALUE)
  @Operation(summary = "Generated data dictionary: field, type, source path, presence rate, "
      + "structured/unstructured, known ambiguity, plus how many loaded documents were rejected per field")
  public DictionaryResponse dictionary(@PathVariable String entity) {
    Catalog.Entry e = catalog.get(entity);
    Map<String, Long> byField = new LinkedHashMap<>();
    jdbc.query("SELECT COALESCE(field_name, '(document)') AS f, COUNT(DISTINCT doc_id) AS n FROM sd_reject"
            + " WHERE entity = ? GROUP BY 1 ORDER BY 1",
        rs -> { byField.put(rs.getString("f"), rs.getLong("n")); }, entity);
    Map<String, Object> counts = jdbc.queryForMap("SELECT COUNT(*) AS documents,"
        + " COUNT(*) FILTER (WHERE outcome = 'LOADED') AS loaded,"
        + " COUNT(*) FILTER (WHERE outcome = 'REJECTED') AS rejected FROM sd_source_document WHERE entity = ?", entity);
    return new DictionaryResponse(e.dictionary(), new LoadStatus((Long) counts.get("documents"),
        (Long) counts.get("loaded"), (Long) counts.get("rejected"), byField));
  }

  @GetMapping(value = "/entities/{entity}/dictionary.md", produces = "text/markdown;charset=UTF-8")
  @Operation(summary = "The data dictionary as a Markdown table")
  public String dictionaryMarkdown(@PathVariable String entity) {
    return DataDictionary.markdown(catalog.get(entity).dictionary());
  }

  @GetMapping("/entities/{entity}/records")
  @Operation(summary = "Search records: structured filters on typed columns combined with a full-text query",
      description = "Filters run in PostgreSQL on the typed columns; 'q' runs in OpenSearch on the "
          + "unstructured text fields. When both are given a record must satisfy both, and results are "
          + "ordered by full-text relevance. Without 'q' results are ordered by doc_uri.")
  public SearchResponse records(
      @PathVariable String entity,
      @Parameter(description = "full-text query over the entity's unstructured fields; all terms must match")
      @RequestParam(required = false) String q,
      @Parameter(description = "structured filter on a typed column, repeatable: column:value, "
          + "column>=value or column<=value, e.g. status:open or reported_date>=2024-03-01")
      @RequestParam(required = false) List<String> filter,
      @RequestParam(defaultValue = "20") int limit,
      @RequestParam(defaultValue = "0") int offset,
      HttpServletRequest request) {
    Decisions.Entity e = catalog.get(entity).entity();
    if (limit < 1 || limit > 200 || offset < 0) {
      throw bad("limit must be 1..200 and offset >= 0");
    }
    // read raw: binding one value to the List above would split it at commas
    String[] raw = request.getParameterValues("filter");
    List<String> filters = raw == null ? List.of() : List.of(raw);
    StringBuilder where = new StringBuilder(" WHERE TRUE");
    List<Object> args = new ArrayList<>();
    for (String f : filters) {
      appendFilter(e, f, where, args);
    }

    Map<String, Double> scores = new LinkedHashMap<>();
    Map<String, Map<String, List<String>>> highlights = new LinkedHashMap<>();
    boolean capped = false;
    boolean fullText = q != null && !q.isBlank();
    if (fullText) {
      capped = fullTextSearch(e, q, scores, highlights);
      where.append(" AND t.doc_id = ANY (?)");
      args.add(scores.keySet().toArray(new String[0]));
    }

    String from = " FROM " + e.table() + " t JOIN sd_source_document s USING (doc_id)";
    List<Hit> hits;
    long total;
    if (fullText) {
      Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
      jdbc.query("SELECT s.doc_uri, t.*" + from + where, rs -> {
        Map<String, Object> row = toRecord(e, rs);
        rows.put((String) row.get("doc_id"), row);
      }, args.toArray());
      total = rows.size();
      hits = scores.keySet().stream().filter(rows::containsKey).skip(offset).limit(limit)
          .map(id -> new Hit(scores.get(id), highlights.getOrDefault(id, Map.of()), rows.get(id))).toList();
    } else {
      total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, Long.class, args.toArray());
      List<Object> paged = new ArrayList<>(args);
      paged.add(limit);
      paged.add(offset);
      hits = jdbc.query("SELECT s.doc_uri, t.*" + from + where + " ORDER BY s.doc_uri LIMIT ? OFFSET ?",
          (rs, i) -> new Hit(null, Map.of(), toRecord(e, rs)), paged.toArray());
    }
    return new SearchResponse(entity, fullText ? q : null, filters, total, offset, limit, capped, hits);
  }

  @GetMapping("/entities/{entity}/records/{docId}")
  @Operation(summary = "One record by document id")
  public Map<String, Object> record(@PathVariable String entity, @PathVariable String docId) {
    Decisions.Entity e = catalog.get(entity).entity();
    List<Map<String, Object>> rows = jdbc.query("SELECT s.doc_uri, t.* FROM " + e.table()
        + " t JOIN sd_source_document s USING (doc_id) WHERE t.doc_id = ?", (rs, i) -> toRecord(e, rs), docId);
    if (rows.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no " + entity + " record with doc_id " + docId
          + "; if the document was rejected it is listed under /api/rejects");
    }
    return rows.get(0);
  }

  @GetMapping("/documents/{docId}/original")
  @Operation(summary = "The source document exactly as it was read, byte for byte, loaded or rejected")
  @ApiResponse(responseCode = "200", description = "the raw bytes, not Base64", content = {
      @Content(mediaType = "application/xml", schema = @Schema(type = "string", format = "binary")),
      @Content(mediaType = "application/json", schema = @Schema(type = "string", format = "binary"))})
  public ResponseEntity<byte[]> original(@PathVariable String docId) {
    List<ResponseEntity<byte[]>> found = jdbc.query(
        "SELECT content, source_format, sha256 FROM sd_source_document WHERE doc_id = ?",
        (rs, i) -> ResponseEntity.ok()
            .contentType("JSON".equals(rs.getString("source_format")) ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_XML)
            .header("X-Content-SHA256", rs.getString("sha256"))
            // source documents are untrusted: never let a browser render or sniff them on this origin
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Disposition", "attachment")
            .body(rs.getBytes("content")), docId);
    if (found.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no document with doc_id " + docId);
    }
    return found.get(0);
  }

  @GetMapping("/rejects")
  @Operation(summary = "Documents that did not fit the decisions, with the reason for each")
  public List<RejectRow> rejects(@RequestParam(required = false) String entity,
                                 @RequestParam(required = false) String reason,
                                 @RequestParam(defaultValue = "500") int limit,
                                 @RequestParam(defaultValue = "0") int offset) {
    if (limit < 1 || limit > 5000 || offset < 0) {
      throw bad("limit must be 1..5000 and offset >= 0");
    }
    return jdbc.query("SELECT r.*, s.doc_uri FROM sd_reject r JOIN sd_source_document s USING (doc_id)"
            + " WHERE (?::text IS NULL OR r.entity = ?) AND (?::text IS NULL OR r.reason_code = ?)"
            + " ORDER BY s.doc_uri, r.reject_id LIMIT ? OFFSET ?",
        (rs, i) -> new RejectRow(rs.getString("doc_id"), rs.getString("doc_uri"), rs.getString("entity"),
            rs.getString("reason_code"), rs.getString("field_name"), rs.getString("source_path"),
            rs.getString("offending_value"), rs.getString("detail")),
        entity, entity, reason, reason, limit, offset);
  }

  /** @return true when OpenSearch had more hits than {@link #FULL_TEXT_HIT_LIMIT} */
  private boolean fullTextSearch(Decisions.Entity e, String q, Map<String, Double> scores,
                                 Map<String, Map<String, List<String>>> highlights) {
    List<Decisions.Field> textFields = e.fieldsWithRole(Decisions.FULLTEXT);
    if (textFields.isEmpty()) {
      throw bad("entity '" + e.entity() + "' has no full-text fields, so 'q' cannot be used");
    }
    ObjectNode body = JSON.createObjectNode();
    body.put("size", FULL_TEXT_HIT_LIMIT).put("_source", false).put("track_total_hits", true);
    ObjectNode match = body.putObject("query").putObject("multi_match");
    match.put("query", q).put("operator", "and").put("type", "cross_fields");
    // source text is untrusted: OpenSearch HTML-escapes it, so the only markup in a fragment is <em>
    ObjectNode hl = body.putObject("highlight").put("encoder", "html").putObject("fields");
    for (Decisions.Field f : textFields) {
      match.withArray("fields").add(f.name());
      hl.putObject(f.name());
    }
    JsonNode response = openSearch.search(e.table(), body);
    for (JsonNode hit : response.path("hits").path("hits")) {
      String id = hit.path("_id").asText();
      scores.put(id, hit.path("_score").asDouble());
      Map<String, List<String>> perField = new LinkedHashMap<>();
      hit.path("highlight").properties().forEach(h -> {
        List<String> fragments = new ArrayList<>();
        h.getValue().forEach(n -> fragments.add(n.asText()));
        perField.put(h.getKey(), fragments);
      });
      highlights.put(id, perField);
    }
    return response.path("hits").path("total").path("value").asLong() > FULL_TEXT_HIT_LIMIT;
  }

  private static void appendFilter(Decisions.Entity e, String raw, StringBuilder where, List<Object> args) {
    Matcher m = FILTER.matcher(raw);
    if (!m.matches()) {
      throw bad("filter '" + raw + "' is not column:value, column>=value or column<=value");
    }
    Decisions.Field f = e.field(m.group(1));
    if (f == null || !f.role().equals(Decisions.COLUMN)) {
      throw bad("'" + m.group(1) + "' is not a typed column of " + e.entity() + "; typed columns: "
          + e.fieldsWithRole(Decisions.COLUMN).stream().map(Decisions.Field::name).toList());
    }
    String value = m.group(3);
    Object arg;
    try {
      arg = switch (f.type()) {
        case Decisions.INTEGER -> Long.valueOf(value);
        case Decisions.DECIMAL -> new BigDecimal(value);
        case Decisions.DATE -> LocalDate.parse(value);
        default -> value;
      };
    } catch (RuntimeException ex) {
      throw bad("filter value '" + value + "' is not a valid " + f.type() + " for column " + f.name());
    }
    // the column name comes from the validated decisions file, never from the request
    where.append(" AND t.").append(f.name()).append(m.group(2).equals(":") ? " = ?" : " " + m.group(2) + " ?");
    args.add(arg);
  }

  private static Map<String, Object> toRecord(Decisions.Entity e, ResultSet rs) throws SQLException {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("doc_id", rs.getString("doc_id"));
    out.put("doc_uri", rs.getString("doc_uri"));
    out.put("source_format", rs.getString("source_format"));
    out.put("record_root", rs.getString("record_root"));
    for (Decisions.Field f : e.fieldsWithRole(Decisions.COLUMN)) {
      Object v = switch (f.type()) {
        case Decisions.INTEGER -> rs.getObject(f.name(), Long.class);
        case Decisions.DECIMAL -> rs.getBigDecimal(f.name());
        case Decisions.DATE -> rs.getObject(f.name(), LocalDate.class);
        default -> rs.getString(f.name());
      };
      out.put(f.name(), v instanceof LocalDate d ? d.toString() : v);
    }
    try {
      out.put("variable", JSON.readTree(rs.getString("variable")));
      out.put("fulltext", JSON.readTree(rs.getString("fulltext")));
    } catch (java.io.IOException ex) {
      throw new SQLException("stored JSONB is not valid JSON", ex);
    }
    return out;
  }

  private static ResponseStatusException bad(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }
}
