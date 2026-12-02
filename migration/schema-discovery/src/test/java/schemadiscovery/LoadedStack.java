package schemadiscovery;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Loader;
import schemadiscovery.extract.OpenSearchClient;
import schemadiscovery.profile.CorpusConfig;
import schemadiscovery.profile.CorpusReader;

/**
 * Real PostgreSQL and OpenSearch in containers, with both corpora profiled and loaded once for all
 * integration tests. Everything the tests assert on comes out of this one run.
 */
final class LoadedStack {

  static final Path OUT = Fixtures.MODULE.resolve("target/it-out");

  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @SuppressWarnings("resource")
  static final GenericContainer<?> OPENSEARCH =
      new GenericContainer<>(DockerImageName.parse("opensearchproject/opensearch:2.19.1"))
          .withEnv("discovery.type", "single-node")
          .withEnv("DISABLE_SECURITY_PLUGIN", "true")
          .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
          .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
          .withExposedPorts(9200)
          .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=60s").forPort(9200)
              .withStartupTimeout(Duration.ofMinutes(4)));

  static final Map<String, Loader.Summary> SUMMARIES = new LinkedHashMap<>();
  static final Map<String, Path> CORPORA = new LinkedHashMap<>();
  static final Map<String, Path> DECISIONS = new LinkedHashMap<>();

  static {
    CORPORA.put("repo", Fixtures.REPO_CORPUS);
    CORPORA.put("synthetic", Fixtures.SYNTHETIC_CORPUS);
    DECISIONS.put("repo", Fixtures.REPO_DECISIONS);
    DECISIONS.put("synthetic", Fixtures.SYNTHETIC_DECISIONS);
    POSTGRES.start();
    OPENSEARCH.start();
    try (Connection c = connection()) {
      for (String corpus : CORPORA.keySet()) {
        Path corpusFile = CORPORA.get(corpus);
        Main.profile(corpusFile, OUT.resolve(corpus));
        Main.contract(OUT.resolve(corpus).resolve("profile.json"), DECISIONS.get(corpus), OUT.resolve(corpus).resolve("contract"));
        CorpusConfig config = CorpusReader.readConfig(corpusFile);
        Loader.Summary summary = Loader.load(config, CorpusReader.baseDir(corpusFile, config),
            Decisions.read(DECISIONS.get(corpus)), c, openSearch());
        SUMMARIES.put(corpus, summary);
        Main.PRETTY.writeValue(OUT.resolve(corpus).resolve("load-summary.json").toFile(), summary);
      }
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  private LoadedStack() {}

  static Connection connection() throws SQLException {
    return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }

  static String openSearchUrl() {
    return "http://" + OPENSEARCH.getHost() + ":" + OPENSEARCH.getMappedPort(9200);
  }

  static OpenSearchClient openSearch() {
    return new OpenSearchClient(openSearchUrl());
  }

  static Loader.EntitySummary summary(String corpus, String entity) {
    return SUMMARIES.get(corpus).entities().stream().filter(e -> e.entity().equals(entity)).findFirst().orElseThrow();
  }
}
