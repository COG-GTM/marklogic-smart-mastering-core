package io.smartmastering.merging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smartmastering.merging.auditing.ProvOService;
import io.smartmastering.merging.support.AbstractSuiteTest;
import io.smartmastering.merging.xml.Ns;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * Not part of the original suites, which call history and rollback through the XQuery libraries only.
 * These tests drive the same auditing test data through the three migrated REST resources.
 */
class RestServicesTest extends AbstractSuiteTest {
  private static final String URI1 = "/source/1/doc1.xml";
  private static final String URI2 = "/source/2/doc2.xml";

  @Autowired private TestRestTemplate rest;
  private final ObjectMapper json = new ObjectMapper();

  @Override
  protected String suite() {
    return "auditing";
  }

  @BeforeEach
  void setup() {
    optionsStore.deleteAll();
    deleteData();
    saveOptions("test-options", "merge-options.xml");
    insertContent(URI1, "doc1.xml");
    insertContent(URI2, "doc2.xml");
  }

  @AfterEach
  void teardown() {
    deleteData();
    optionsStore.deleteAll();
  }

  private ResponseEntity<String> call(HttpMethod method, String pathAndQuery) {
    return rest.exchange(URI.create(rest.getRootUri() + pathAndQuery), method, null, String.class);
  }

  @Test
  void mergeHistoryAndRollbackOverHttp() throws Exception {
    ResponseEntity<String> merged = call(HttpMethod.POST,
        "/v1/resources/sm-merge?rs:uri=" + URI1 + "&rs:uri=" + URI2 + "&rs:options=test-options");
    assertEquals(200, merged.getStatusCode().value());
    assertEquals("sandbox; default-src 'none'", merged.getHeaders().getFirst("Content-Security-Policy"));
    String mergedUri = firstMergedUri();
    assertEquals(List.of(Ns.ARCHIVED_COLL), documents.collections(URI1));
    // build-semantic-info is not on the merge path in the XQuery; the service keeps it off by default
    assertTrue(triples.graph(ProvOService.AUDITING_GRAPH).isEmpty());

    JsonNode docHistory = json.readTree(
        call(HttpMethod.GET, "/v1/resources/sm-history-document?rs:uri=" + mergedUri).getBody());
    assertEquals(1, docHistory.get("activities").size());
    assertEquals("merge", docHistory.get("activities").get(0).get("type").asText());
    assertEquals(mergedUri, docHistory.get("activities").get(0).get("resultUri").asText());
    assertEquals(2, docHistory.get("activities").get(0).get("wasDerivedFromUris").size());

    ResponseEntity<String> receipt = call(HttpMethod.GET,
        "/v1/documents?uri=" + docHistory.get("activities").get(0).get("auditUri").asText());
    assertEquals(200, receipt.getStatusCode().value());
    assertTrue(receipt.getBody().contains("http://www.w3.org/ns/prov#"));
    assertEquals("sandbox; default-src 'none'", receipt.getHeaders().getFirst("Content-Security-Policy"));
    org.springframework.http.HttpHeaders xml = new org.springframework.http.HttpHeaders();
    xml.setContentType(org.springframework.http.MediaType.APPLICATION_XML);
    ResponseEntity<String> shadow = rest.exchange(
        URI.create(rest.getRootUri() + "/v1/documents?uri="
            + docHistory.get("activities").get(0).get("auditUri").asText()),
        HttpMethod.PUT, new org.springframework.http.HttpEntity<>("<x/>", xml), String.class);
    assertEquals(400, shadow.getStatusCode().value());

    JsonNode propHistory = json.readTree(
        call(HttpMethod.GET, "/v1/resources/sm-history-properties?rs:uri=" + mergedUri + "&rs:property=PersonSex").getBody());
    assertEquals(1, propHistory.size());
    assertTrue(propHistory.has("PersonSex"));

    ResponseEntity<String> rollback = call(HttpMethod.DELETE, "/v1/resources/sm-merge?rs:mergedUri=" + mergedUri);
    assertEquals(200, rollback.getStatusCode().value());
    assertTrue(json.readTree(rollback.getBody()).get("success").asBoolean());
    // as in the XQuery, the restored sources get the on-merge collections minus mdm-archived
    for (String uri : List.of(URI1, URI2)) {
      assertTrue(documents.collections(uri).contains(Ns.CONTENT_COLL));
      assertFalse(documents.collections(uri).contains(Ns.ARCHIVED_COLL));
    }
    assertTrue(documents.collections(mergedUri).contains(Ns.ARCHIVED_COLL));

    docHistory = json.readTree(call(HttpMethod.GET, "/v1/resources/sm-history-document?rs:uri=" + URI1).getBody());
    assertEquals("rollback", docHistory.get("activities").get(0).get("type").asText());
    assertEquals("merge", docHistory.get("activities").get(1).get("type").asText());
  }

  @Autowired
  private org.springframework.transaction.PlatformTransactionManager txManager;

  @Autowired
  private io.smartmastering.merging.store.UsageMetrics usageMetrics;

  @Test
  void telemetryDoesNotConflictBetweenConcurrentMerges() throws Exception {
    org.springframework.transaction.support.TransactionTemplate tx =
        new org.springframework.transaction.support.TransactionTemplate(txManager);
    tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
    long before = usageMetrics.usageCount();
    tx.executeWithoutResult(status -> {
      usageMetrics.usageCount(); // takes the snapshot of this merge transaction
      try {
        // another merge increments the counter and commits meanwhile
        java.util.concurrent.CompletableFuture.runAsync(usageMetrics::increment).get();
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
      usageMetrics.increment();
    });
    assertEquals(before + 2, usageMetrics.usageCount());
  }

  @Test
  void oversizedInlineOptionsAreRejected() {
    String open = "<options xmlns=\"" + Ns.MERGING + "\"><x>";
    String body = open + "a".repeat(io.smartmastering.merging.merge.MergeEngine.MAX_OPTIONS_BYTES) + "</x></options>";
    org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_XML);
    for (String preview : List.of("&rs:preview=true", "")) {
      ResponseEntity<String> r = rest.exchange(
          URI.create(rest.getRootUri() + "/v1/resources/sm-merge?rs:uri=" + URI1 + "&rs:uri=" + URI2 + preview),
          HttpMethod.POST, new org.springframework.http.HttpEntity<>(body, headers), String.class);
      assertEquals(400, r.getStatusCode().value());
      assertTrue(r.getBody().contains("Inline merge options are larger than"), r.getBody());
    }
    assertEquals(List.of(Ns.CONTENT_COLL), documents.collections(URI1));
    assertEquals(List.of(Ns.CONTENT_COLL), documents.collections(URI2));
    assertEquals(0, audits.count());
  }

  @Test
  void requiredParameters() throws Exception {
    ResponseEntity<String> r = call(HttpMethod.POST, "/v1/resources/sm-merge?rs:options=test-options");
    assertEquals(400, r.getStatusCode().value());
    assertEquals("uri parameter is required", json.readTree(r.getBody()).at("/errorResponse/message").asText());

    r = call(HttpMethod.POST, "/v1/resources/sm-merge?rs:uri=" + URI1);
    assertEquals(400, r.getStatusCode().value());
    assertEquals("A valid option parameter or option config in the POST body is required.",
        json.readTree(r.getBody()).at("/errorResponse/message").asText());

    r = call(HttpMethod.DELETE, "/v1/resources/sm-merge");
    assertEquals(400, r.getStatusCode().value());
    assertEquals("mergedUri parameter is required", json.readTree(r.getBody()).at("/errorResponse/message").asText());

    assertEquals(400, call(HttpMethod.GET, "/v1/resources/sm-history-document").getStatusCode().value());
    assertEquals(400, call(HttpMethod.GET, "/v1/resources/sm-history-properties").getStatusCode().value());
  }
}
