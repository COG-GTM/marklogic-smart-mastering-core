package schemadiscovery;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import schemadiscovery.api.ApiApplication;
import schemadiscovery.extract.Loader;

/** The consumer API over real PostgreSQL and OpenSearch (Testcontainers), loaded with both corpora. */
@SpringBootTest(classes = ApiApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @DynamicPropertySource
  static void stack(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", LoadedStack.POSTGRES::getJdbcUrl);
    r.add("spring.datasource.username", LoadedStack.POSTGRES::getUsername);
    r.add("spring.datasource.password", LoadedStack.POSTGRES::getPassword);
    r.add("sd.opensearch-url", LoadedStack::openSearchUrl);
    r.add("sd.profiles", () -> LoadedStack.OUT.resolve("repo/profile.json") + "," + LoadedStack.OUT.resolve("synthetic/profile.json"));
    r.add("sd.decisions", () -> Fixtures.REPO_DECISIONS + "," + Fixtures.SYNTHETIC_DECISIONS);
  }

  @LocalServerPort
  int port;

  @Autowired
  TestRestTemplate rest;

  private ResponseEntity<String> call(String pathAndQuery) {
    return rest.getForEntity(URI.create("http://localhost:" + port + pathAndQuery), String.class);
  }

  private JsonNode get(String pathAndQuery) throws Exception {
    ResponseEntity<String> r = call(pathAndQuery);
    assertThat(r.getStatusCode()).as(pathAndQuery + " -> " + r.getBody()).isEqualTo(HttpStatus.OK);
    return JSON.readTree(r.getBody());
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }

  private static Set<String> ids(JsonNode response, String column) {
    Set<String> out = new TreeSet<>();
    response.path("items").forEach(i -> out.add(i.path("record").path(column).asText()));
    return out;
  }

  @Test
  void listsEntitiesAndLabelsTheSyntheticOne() throws Exception {
    JsonNode entities = get("/api/entities");
    assertThat(entities).extracting(e -> e.path("entity").asText()).containsExactly("person", "organization", "incident");
    assertThat(entities.get(2).path("synthetic").asBoolean()).isTrue();
    assertThat(entities.get(2).path("description").asText()).startsWith("SYNTHETIC");
    assertThat(entities.get(0).path("synthetic").asBoolean()).isFalse();
  }

  @Test
  void combinesStructuredFilterWithFullTextQuery() throws Exception {
    // "overheating" is written for pair index k = i / 2 with k % 4 == 1 (documents 2, 3, 10, 11, 18, 19, 26, 27,
    // 34, 35, 42, 43); status is exactly "open" for k % 6 == 1 (documents 2, 3, 26, 27). #3 has the short
    // narrative, and none of 2, 26, 27 is rejected.
    JsonNode both = get("/api/entities/incident/records?q=overheating&filter=" + enc("status:open"));
    assertThat(ids(both, "incident_id")).containsExactly("INC-0002", "INC-0026", "INC-0027");
    assertThat(both.path("total").asInt()).isEqualTo(3);
    for (JsonNode item : both.path("items")) {
      assertThat(item.path("record").path("status").asText()).isEqualTo("open");
      assertThat(item.path("record").path("fulltext").path("narrative").get(0).asText()).contains("overheating");
      assertThat(item.path("score").asDouble()).isPositive();
      assertThat(item.path("highlights").path("narrative").get(0).asText()).contains("<em>overheating</em>");
    }

    // each half on its own returns more, and the combination is their intersection
    JsonNode textOnly = get("/api/entities/incident/records?limit=200&q=overheating");
    JsonNode filterOnly = get("/api/entities/incident/records?limit=200&filter=" + enc("status:open"));
    assertThat(ids(textOnly, "incident_id")).hasSizeGreaterThan(3).containsAll(ids(both, "incident_id"));
    assertThat(ids(filterOnly, "incident_id")).hasSizeGreaterThan(3).containsAll(ids(both, "incident_id"));
    Set<String> intersection = new TreeSet<>(ids(textOnly, "incident_id"));
    intersection.retainAll(ids(filterOnly, "incident_id"));
    assertThat(intersection).isEqualTo(ids(both, "incident_id"));
  }

  @Test
  void typedFiltersCompareAsTypes() throws Exception {
    JsonNode comma = get("/api/entities/incident/records?filter=" + enc("status:open,closed"));
    assertThat(comma.path("filters")).hasSize(1);
    assertThat(comma.path("filters").get(0).asText()).isEqualTo("status:open,closed");
    assertThat(comma.path("total").asLong()).isZero();

    JsonNode severe = get("/api/entities/incident/records?limit=200&filter=" + enc("severity>=4"));
    assertThat(severe.path("items")).isNotEmpty().allSatisfy(i ->
        assertThat(i.path("record").path("severity").asInt()).isGreaterThanOrEqualTo(4));
    // 2024-01-01 + 3i days within [2024-01-10, 2024-01-20] means i in 3..6; #5 is rejected
    JsonNode january = get("/api/entities/incident/records?filter=" + enc("reported_date>=2024-01-10")
        + "&filter=" + enc("reported_date<=2024-01-20"));
    assertThat(ids(january, "incident_id")).containsExactly("INC-0003", "INC-0004", "INC-0006");
    assertThat(january.path("items").get(0).path("record").path("reported_date").asText()).isEqualTo("2024-01-10");
  }

  @Test
  void fullTextFindsWordsInsideXmlMixedContentAndInNotes() throws Exception {
    // #4 is XML whose narrative wraps "conveyor B" and "vibrating" in inline elements
    JsonNode hit = get("/api/entities/incident/records?q=" + enc("conveyor vibrating") + "&filter=" + enc("incident_id:INC-0004"));
    assertThat(hit.path("total").asInt()).isEqualTo(1);
    String docId = hit.path("items").get(0).path("record").path("doc_id").asText();
    ResponseEntity<byte[]> original = rest.getForEntity(URI.create("http://localhost:" + port + "/api/documents/" + docId + "/original"), byte[].class);
    byte[] file = Files.readAllBytes(Fixtures.MODULE.resolve("corpora/synthetic/documents/incident-0004.xml"));
    assertThat(original.getBody()).isEqualTo(file);
    assertThat(new String(file, StandardCharsets.UTF_8)).contains("<equipment>conveyor B</equipment> was <symptom>vibrating</symptom>");
    assertThat(original.getHeaders().getFirst("X-Content-SHA256")).isEqualTo(Loader.sha256(file));

    JsonNode notes = get("/api/entities/incident/records?q=supervisor");
    assertThat(notes.path("items")).isNotEmpty().allSatisfy(i ->
        assertThat(i.path("highlights").has("notes")).isTrue());
  }

  @Test
  void combinedSearchWorksOnTheRepositoryCorpus() throws Exception {
    // examples/dhf-flow/data/Organizations/Source1/org1.json: orgName "Besto", mission starts "Excepteur deserunt"
    JsonNode r = get("/api/entities/organization/records?q=" + enc("Excepteur deserunt") + "&filter=" + enc("name:Besto"));
    assertThat(r.path("items")).isNotEmpty().allSatisfy(i ->
        assertThat(i.path("record").path("name").asText()).isEqualTo("Besto"));
    assertThat(ids(r, "doc_uri")).contains("examples/dhf-flow/data/Organizations/Source1/org1.json");
    JsonNode people = get("/api/entities/person/records?limit=200&filter=" + enc("postal_code:04101"));
    assertThat(people.path("items")).isNotEmpty().allSatisfy(i ->
        assertThat(i.path("record").path("postal_code").asText()).isEqualTo("04101"));
  }

  @Test
  void everyRecordTheApiReturnsValidatesAgainstTheGeneratedJsonSchema() throws Exception {
    for (String entity : List.of("person", "organization", "incident")) {
      JsonNode schemaNode = get("/api/entities/" + entity + "/schema");
      assertThat(schemaNode.path("$schema").asText()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
      JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schemaNode);
      JsonNode page = get("/api/entities/" + entity + "/records?limit=200");
      assertThat(page.path("total").asInt()).as(entity).isEqualTo(page.path("items").size()).isPositive();
      List<String> problems = new ArrayList<>();
      for (JsonNode item : page.path("items")) {
        for (ValidationMessage m : schema.validate(item.path("record"))) {
          problems.add(item.path("record").path("doc_uri").asText() + ": " + m.getMessage());
        }
      }
      assertThat(problems).as(entity).isEmpty();
      // the schema is not vacuous: a wrong type is caught
      JsonNode broken = page.path("items").get(0).path("record").deepCopy();
      ((com.fasterxml.jackson.databind.node.ObjectNode) broken).put("source_format", 7).put("not_in_schema", true);
      assertThat(schema.validate(broken)).hasSizeGreaterThanOrEqualTo(2);
    }
    JsonNode incident = get("/api/entities/incident/schema");
    assertThat(incident.path("description").asText()).startsWith("SYNTHETIC");
    JsonNode severity = incident.path("properties").path("severity");
    assertThat(severity.path("type")).extracting(JsonNode::asText).containsExactly("integer", "null");
    assertThat(severity.path("x-trust").asText()).isEqualTo("typed-after-decision");
    assertThat(severity.path("x-known-ambiguities")).extracting(JsonNode::asText).contains("TYPE_CONFLICT");
    assertThat(incident.path("properties").path("reported_date").path("format").asText()).isEqualTo("date");
    assertThat(incident.path("properties").path("variable").path("properties").path("reporter").path("type"))
        .extracting(JsonNode::asText).containsExactly("object", "string");
  }

  @Test
  void dataDictionaryTellsTheConsumerWhatEachFieldIsAndHowFarToTrustIt() throws Exception {
    JsonNode response = get("/api/entities/incident/dictionary");
    JsonNode dictionary = response.path("dictionary");
    assertThat(dictionary.path("synthetic").asBoolean()).isTrue();
    // load status, from the database: 52 read, 39 loaded, 13 rejected
    assertThat(response.path("load").path("documents").asInt()).isEqualTo(52);
    assertThat(response.path("load").path("loaded").asInt()).isEqualTo(39);
    assertThat(response.path("load").path("rejected").asInt()).isEqualTo(13);
    // 12, 13, 20, 21, 44 for the date and 22 ("unknown")
    assertThat(response.path("load").path("rejectsByField").path("reported_date").asInt()).isEqualTo(6);

    JsonNode date = row(dictionary, "reported_date");
    assertThat(date.path("type").asText()).isEqualTo("date");
    assertThat(date.path("sourcePaths")).extracting(JsonNode::asText).containsExactly("reportedDate");
    assertThat(date.path("recordsPresent").asInt()).isEqualTo(43);
    assertThat(date.path("records").asInt()).isEqualTo(49);
    assertThat(date.path("presenceRate").asDouble()).isEqualTo(0.8776);
    assertThat(date.path("classification").asText()).isEqualTo("semi-structured");
    assertThat(date.path("trust").asText()).isEqualTo("typed-after-decision");
    assertThat(date.path("ambiguities")).extracting(a -> a.path("code").asText())
        .contains("DATE_FORMAT_CONFLICT", "DAY_MONTH_ORDER", "OPTIONAL");
    assertThat(date.path("storage").asText()).isEqualTo("PostgreSQL column sd_incident.reported_date DATE");

    // id (JSON, 24 records) and @id (XML, 23 records) feed one column
    JsonNode id = row(dictionary, "incident_id");
    assertThat(id.path("recordsPresent").asInt()).isEqualTo(47);
    assertThat(id.path("required").asBoolean()).isTrue();

    JsonNode narrative = row(dictionary, "fulltext.narrative");
    assertThat(narrative.path("classification").asText()).isEqualTo("unstructured");
    assertThat(narrative.path("trust").asText()).isEqualTo("free-text");
    assertThat(narrative.path("storage").asText()).startsWith("OpenSearch index sd_incident field narrative");
    assertThat(row(dictionary, "variable.reporter").path("trust").asText()).isEqualTo("as-found");
    assertThat(row(dictionary, "status").path("trust").asText()).isEqualTo("typed-clean");
    assertThat(row(dictionary, "variable._unmapped.details/readings/psi").path("trust").asText()).isEqualTo("unmapped");

    ResponseEntity<String> md = call("/api/entities/incident/dictionary.md");
    assertThat(md.getHeaders().getContentType().toString()).startsWith("text/markdown");
    assertThat(md.getBody()).startsWith("# Data dictionary: `incident` (SYNTHETIC corpus)").contains("| `reported_date` | date |");

    JsonNode person = get("/api/entities/person/dictionary").path("dictionary");
    assertThat(row(person, "(original document) /envelope/headers/id").path("trust").asText()).isEqualTo("original-only");
    assertThat(row(person, "postal_code").path("ambiguities")).extracting(a -> a.path("code").asText()).contains("TYPE_CONFLICT");
  }

  private static JsonNode row(JsonNode dictionary, String field) {
    for (JsonNode r : dictionary.path("rows")) {
      if (r.path("field").asText().equals(field)) {
        return r;
      }
    }
    throw new AssertionError("no dictionary row for " + field);
  }

  @Test
  void rejectsAreVisibleToTheConsumerWithReasonAndOriginal() throws Exception {
    JsonNode rejects = get("/api/rejects?entity=incident");
    assertThat(rejects).hasSize(14);
    Set<String> uris = new TreeSet<>();
    rejects.forEach(r -> uris.add(r.path("docUri").asText()));
    assertThat(uris).isEqualTo(ExtractionLoadTest.EXPECTED_SYNTHETIC_REJECTS.keySet());

    JsonNode ambiguous = get("/api/rejects?entity=incident&reason=AMBIGUOUS_DATE");
    assertThat(ambiguous).hasSize(5).allSatisfy(r -> {
      assertThat(r.path("field").asText()).isEqualTo("reported_date");
      assertThat(r.path("offendingValue").asText()).matches("\\d{2}/\\d{2}/2024");
      assertThat(r.path("detail").asText()).contains("both");
    });

    // a rejected document is not a record, but its original is still served unchanged
    String docId = Loader.docId("synthetic", "documents/incident-9001-malformed.xml");
    assertThat(call("/api/entities/incident/records/" + docId).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    ResponseEntity<byte[]> original = rest.getForEntity(URI.create("http://localhost:" + port + "/api/documents/" + docId + "/original"), byte[].class);
    assertThat(original.getBody()).isEqualTo(Files.readAllBytes(
        Fixtures.MODULE.resolve("corpora/synthetic/documents/incident-9001-malformed.xml")));
  }

  @Test
  void singleRecordAndErrors() throws Exception {
    String docId = Loader.docId("synthetic", "documents/incident-0002.xml");
    JsonNode record = get("/api/entities/incident/records/" + docId);
    assertThat(record.path("incident_id").asText()).isEqualTo("INC-0002");
    assertThat(record.path("reported_date").asText()).isEqualTo("2024-01-07");
    assertThat(record.path("source_format").asText()).isEqualTo("XML");

    assertThat(call("/api/entities/nothing/records").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(call("/api/entities/incident/records?filter=" + enc("severity:high")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(call("/api/entities/incident/records?filter=" + enc("reporter:x")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(call("/api/entities/incident/records?filter=" + enc("status;drop")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    // person has no full-text fields, so q is refused rather than silently ignored
    assertThat(call("/api/entities/person/records?q=jones").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void openApiDocumentDescribesTheEndpoints() throws Exception {
    JsonNode api = get("/v3/api-docs");
    assertThat(api.path("openapi").asText()).startsWith("3.");
    assertThat(api.path("info").path("title").asText()).isEqualTo("Schema discovery consumer API");
    List<String> paths = new ArrayList<>();
    api.path("paths").fieldNames().forEachRemaining(paths::add);
    assertThat(paths).containsExactlyInAnyOrder("/api/entities", "/api/entities/{entity}/schema",
        "/api/entities/{entity}/dictionary", "/api/entities/{entity}/dictionary.md", "/api/entities/{entity}/records",
        "/api/entities/{entity}/records/{docId}", "/api/documents/{docId}/original", "/api/rejects");
    List<String> params = new ArrayList<>();
    api.path("paths").path("/api/entities/{entity}/records").path("get").path("parameters")
        .forEach(p -> params.add(p.path("name").asText()));
    assertThat(params).contains("entity", "q", "filter", "limit", "offset");
    JsonNode original = api.path("paths").path("/api/documents/{docId}/original").path("get")
        .path("responses").path("200").path("content");
    List<String> mediaTypes = new ArrayList<>();
    original.fieldNames().forEachRemaining(mediaTypes::add);
    assertThat(mediaTypes).containsExactlyInAnyOrder("application/xml", "application/json");
    // no schema: the body is the document itself, of unknown shape, neither a JSON string nor Base64
    original.forEach(c -> assertThat(c.has("schema")).isFalse());
    Files.writeString(LoadedStack.OUT.resolve("openapi.json"), Main.PRETTY.writeValueAsString(api));
  }
}
