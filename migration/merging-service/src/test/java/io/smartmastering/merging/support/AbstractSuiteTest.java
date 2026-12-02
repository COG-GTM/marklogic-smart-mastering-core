package io.smartmastering.merging.support;

import io.smartmastering.merging.auditing.HistoryService;
import io.smartmastering.merging.merge.MergeEngine;
import io.smartmastering.merging.merge.MergingService;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.store.AuditStore;
import io.smartmastering.merging.store.DocumentStore;
import io.smartmastering.merging.store.OptionsStore;
import io.smartmastering.merging.store.TripleStore;
import io.smartmastering.merging.store.UsageMetrics;
import io.smartmastering.merging.survivorship.AlgorithmRegistry;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Runs the service against a PostgreSQL started by Testcontainers and reads test data straight from the
 * original marklogic-unit-test suite directories (system property ml.suites.dir).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractSuiteTest {

  @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  static {
    POSTGRES.start();
  }

  @Autowired protected MergingService merging;
  @Autowired protected MergeEngine engine;
  @Autowired protected HistoryService history;
  @Autowired protected DocumentStore documents;
  @Autowired protected OptionsStore optionsStore;
  @Autowired protected AuditStore audits;
  @Autowired protected TripleStore triples;
  @Autowired protected UsageMetrics metrics;
  @Autowired protected AlgorithmRegistry registry;
  @Autowired protected JdbcTemplate jdbc;

  /** Name of the suite directory under src/test/ml-modules/root/test/suites. */
  protected abstract String suite();

  private static Path suitesDir() {
    return Path.of(System.getProperty("ml.suites.dir", "../../src/test/ml-modules/root/test/suites"));
  }

  /** test:get-test-file. */
  protected Document testFile(String name) {
    try {
      return Xml.parse(Files.readString(suitesDir().resolve(suite()).resolve("test-data").resolve(name), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read test data " + name + " of suite " + suite(), e);
    }
  }

  /** The source of a test module of the suite, used to read expected results out of the original tests. */
  protected String suiteFile(String name) {
    try {
      return Files.readString(suitesDir().resolve(suite()).resolve(name), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read " + name + " of suite " + suite(), e);
    }
  }

  protected void saveOptions(String name, String file) {
    merging.saveOptions(name, testFile(file).getDocumentElement());
  }

  protected MergeOptions options(String name) {
    return merging.getOptions(name);
  }

  protected void insertContent(String uri, String file) {
    merging.insertDocument(uri, testFile(file), List.of(Ns.CONTENT_COLL));
  }

  protected List<StoredDocument> docs(List<String> uris) {
    List<StoredDocument> out = new ArrayList<>();
    for (String uri : uris) {
      out.add(documents.get(uri));
    }
    return out;
  }

  /** The teardown.xqy of the suites: remove content, merged, archived and audit data and the triples. */
  protected void deleteData() {
    jdbc.update("DELETE FROM triples");
    jdbc.update("DELETE FROM documents");
    jdbc.update("DELETE FROM audit_records");
  }

  /** cts:uris((), "limit=1", cts:collection-query("mdm-merged")). */
  protected String firstMergedUri() {
    return documents.urisInCollection(Ns.MERGED_COLL).get(0);
  }

  protected static Element child(Element parent, String ns, String local) {
    return Xml.child(parent, ns, local);
  }
}
