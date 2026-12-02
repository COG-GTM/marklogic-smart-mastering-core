package io.smartmastering.merging;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smartmastering.merging.auditing.ProvOService;
import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.support.AbstractSuiteTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Not part of the original suites. With merging.auditing.prov-o-enabled=true a merge also writes the
 * PROV-O triples of auditing:build-semantic-info to the mdm-auditing graph.
 */
@TestPropertySource(properties = "merging.auditing.prov-o-enabled=true")
class ProvOEnabledTest extends AbstractSuiteTest {
  private static final String PROV = "http://www.w3.org/ns/prov#";
  private static final String RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type";

  @Override
  protected String suite() {
    return "auditing";
  }

  @AfterEach
  void teardown() {
    deleteData();
    optionsStore.deleteAll();
  }

  @Test
  void mergeWritesProvOTriples() {
    optionsStore.deleteAll();
    deleteData();
    saveOptions("test-options", "merge-options.xml");
    insertContent("/source/1/doc1.xml", "doc1.xml");
    insertContent("/source/2/doc2.xml", "doc2.xml");
    merging.saveMergeModelsByUri(List.of("/source/1/doc1.xml", "/source/2/doc2.xml"), options("test-options"));
    String mergedUri = firstMergedUri();

    List<Triple> graph = triples.graph(ProvOService.AUDITING_GRAPH);
    assertFalse(graph.isEmpty());
    assertTrue(graph.stream().anyMatch(t -> t.predicate().equals(RDF_TYPE) && t.object().equals(PROV + "Activity")), graph.toString());
    assertTrue(graph.stream().anyMatch(t -> t.predicate().equals(RDF_TYPE) && t.object().equals(PROV + "Entity")), graph.toString());
    assertTrue(graph.stream().anyMatch(t -> t.predicate().startsWith(PROV) && t.object().contains(mergedUri)
        || t.subject().contains(mergedUri)), graph.toString());
  }
}
