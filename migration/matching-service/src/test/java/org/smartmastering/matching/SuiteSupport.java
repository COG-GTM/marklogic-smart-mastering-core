package org.smartmastering.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.TestInstance;
import org.smartmastering.matching.content.ContentDocument;
import org.smartmastering.matching.options.MatchOptionsService;
import org.smartmastering.matching.store.BlockStore;
import org.smartmastering.matching.store.DocumentStore;
import org.smartmastering.matching.store.Telemetry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared plumbing for the ported marklogic-unit-test suites: starts PostgreSQL and OpenSearch with Testcontainers,
 * boots the service against them, and reads test data from the original suite directories
 * (src/test/ml-modules/root/test/suites) so the JUnit ports use the very same files.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class SuiteSupport {
  static final String MERGE_ACTION = "merge";
  static final String NOTIFY_ACTION = "notify";
  static final ObjectMapper JSON = new ObjectMapper();

  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

  static final GenericContainer<?> OPENSEARCH =
      new GenericContainer<>(DockerImageName.parse("opensearchproject/opensearch:2.19.1"))
          .withEnv("discovery.type", "single-node")
          .withEnv("DISABLE_SECURITY_PLUGIN", "true")
          .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
          .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
          .withExposedPorts(9200)
          .waitingFor(Wait.forHttp("/_cluster/health").forPort(9200).forStatusCode(200))
          .withStartupTimeout(Duration.ofMinutes(4));

  static {
    // Started once and shared by every suite; Testcontainers removes them when the JVM exits.
    POSTGRES.start();
    OPENSEARCH.start();
  }

  @DynamicPropertySource
  static void containers(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add("matching.opensearch.url",
        () -> "http://" + OPENSEARCH.getHost() + ":" + OPENSEARCH.getMappedPort(9200));
  }

  @Autowired Matcher matcher;
  @Autowired MatchOptionsService options;
  @Autowired DocumentStore documents;
  @Autowired BlockStore blocks;
  @Autowired Telemetry telemetry;
  @LocalServerPort int port;

  /** Name of the suite directory under src/test/ml-modules/root/test/suites. */
  abstract String suite();

  /** test:get-test-file */
  String testFile(String name) {
    Path dir = Path.of(System.getProperty("ml.test.suites", "../../src/test/ml-modules/root/test/suites"));
    try {
      return Files.readString(dir.resolve(suite()).resolve("test-data").resolve(name));
    } catch (IOException e) {
      throw new IllegalStateException("Missing test file " + name + " for suite " + suite(), e);
    }
  }

  /** fn:doc($uri) */
  ContentDocument doc(String uri) {
    return documents.document(uri).orElse(null);
  }

  /** test:http-post against the sm-match resource; returns {status, body}. */
  HttpResponse<String> postSmMatch(String query, String jsonBody) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/resources/sm-match?" + query))
        .header("Content-Type", "application/json")
        .header("Accept", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
        .build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  static String urlEncode(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }

  /** test:assert-same-values: equal as multisets. */
  static void assertSameValues(Collection<String> expected, Collection<String> actual) {
    List<String> e = new ArrayList<>(expected);
    List<String> a = new ArrayList<>(actual);
    e.sort(null);
    a.sort(null);
    assertEquals(e, a);
  }

  static List<MatchResults.Result> withThreshold(MatchResults results, String label) {
    return results.results().stream().filter(r -> r.threshold().equals(label)).toList();
  }

  static List<String> uris(List<MatchResults.Result> results) {
    return results.stream().map(MatchResults.Result::uri).toList();
  }

  static List<String> strings(JsonNode array) {
    List<String> out = new ArrayList<>();
    array.forEach(n -> out.add(n.asText()));
    return out;
  }

  /** The stand-in for the query maps that filter-for-required-queries.xqy builds. */
  record TestQuery(String qname, String values, double weight) implements Matcher.Weighted {}
}
