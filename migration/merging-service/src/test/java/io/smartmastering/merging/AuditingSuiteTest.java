package io.smartmastering.merging;

import static io.smartmastering.merging.support.MlAssert.assertSameValues;
import static io.smartmastering.merging.support.MlAssert.xml;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.smartmastering.merging.auditing.HistoryValues;
import io.smartmastering.merging.support.AbstractSuiteTest;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.w3c.dom.Element;

/** Port of src/test/ml-modules/root/test/suites/auditing. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuditingSuiteTest extends AbstractSuiteTest {
  // lib/lib.xqy
  private static final String URI1 = "/source/1/doc1.xml";
  private static final String URI2 = "/source/2/doc2.xml";
  private static final String URI3 = "/source/1/doc3.xml";
  private static final String URI4 = "/source/2/doc4.xml";
  private static final String OPTIONS_NAME = "test-options";

  private final ObjectMapper json = new ObjectMapper();

  @Override
  protected String suite() {
    return "auditing";
  }

  /** suite-setup.xqy */
  @BeforeAll
  void suiteSetup() {
    optionsStore.deleteAll();
    deleteData();
    saveOptions(OPTIONS_NAME, "merge-options.xml");
  }

  /** suite-teardown.xqy */
  @AfterAll
  void suiteTeardown() {
    optionsStore.deleteAll();
  }

  /** setup.xqy: load the four documents, then merge doc1 and doc2. */
  @BeforeEach
  void setup() {
    insertContent(URI1, "doc1.xml");
    insertContent(URI2, "doc2.xml");
    insertContent(URI3, "doc3.xml");
    insertContent(URI4, "doc4.xml");
    merging.saveMergeModelsByUri(List.of(URI1, URI2), options(OPTIONS_NAME));
  }

  /** teardown.xqy */
  @AfterEach
  void teardown() {
    deleteData();
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> activities(String uri) {
    return (List<Map<String, Object>>) history.documentHistory(uri).get("activities");
  }

  @SuppressWarnings("unchecked")
  private static List<String> derivedFrom(Map<String, Object> activity) {
    return (List<String>) activity.get("wasDerivedFromUris");
  }

  @Test
  @DisplayName("document-history.sjs")
  void documentHistory() {
    String mergedUri = firstMergedUri();
    Map<String, Object> activity = activities(mergedUri).get(0);

    assertEquals("merge", activity.get("type"));
    assertEquals(2, derivedFrom(activity).size());

    merging.rollbackMerge(mergedUri, true);

    // check merged doc history
    List<Map<String, Object>> postRollback = activities(mergedUri);
    assertEquals(3, postRollback.size());

    assertEquals("rollback", postRollback.get(0).get("type"));
    assertEquals(1, derivedFrom(postRollback.get(0)).size());
    assertEquals(mergedUri, derivedFrom(postRollback.get(0)).get(0));
    assertTrue(List.of(URI1, URI2).contains(postRollback.get(0).get("resultUri")));

    assertEquals("rollback", postRollback.get(1).get("type"));
    assertEquals(1, derivedFrom(postRollback.get(1)).size());
    assertEquals(mergedUri, derivedFrom(postRollback.get(1)).get(0));
    assertTrue(List.of(URI1, URI2).contains(postRollback.get(1).get("resultUri")));

    // check doc1 history
    List<Map<String, Object>> doc1 = activities(URI1);
    assertEquals(2, doc1.size());

    assertEquals("rollback", doc1.get(0).get("type"));
    assertEquals(1, derivedFrom(doc1.get(0)).size());
    assertEquals(mergedUri, derivedFrom(doc1.get(0)).get(0));
    assertEquals(URI1, doc1.get(0).get("resultUri"));

    assertEquals("merge", doc1.get(1).get("type"));
    assertEquals(2, derivedFrom(doc1.get(1)).size());
    assertEquals(mergedUri, doc1.get(1).get("resultUri"));
  }

  @Test
  @DisplayName("history-single-merge.sjs")
  void historySingleMerge() {
    String mergedUri = firstMergedUri();

    // Check the history on the merged document, on doc1 and on doc2
    for (String uri : List.of(mergedUri, URI1, URI2)) {
      List<Map<String, Object>> actual = activities(uri);
      assertEquals(1, actual.size());
      assertEquals("merge", actual.get(0).get("type"));
      assertEquals(2, derivedFrom(actual.get(0)).size());
      assertEquals(mergedUri, actual.get(0).get("resultUri"));
    }
  }

  @Test
  @DisplayName("normalize-value-for-tracing.xqy")
  void normalizeValueForTracing() throws Exception {
    // Property with a numeric value
    assertEquals("46", HistoryValues.normalizeValueForTracing(json.readTree("{\"Age\": 46}")));

    // Property with a boolean value
    assertEquals("true", HistoryValues.normalizeValueForTracing(json.readTree("{\"Something\": true}")));

    // Property that has multiple text nodes
    assertEquals("LINDSEY JONES", HistoryValues.normalizeValueForTracing(json.readTree(
        "{\"PersonNameType\": {\"PersonSurName\":\"JONES\", \"PersonGivenName\":\"LINDSEY\"}}")));

    // Property that has several text nodes
    assertEquals("72980 LONDONDERRY SPRINGFIELD 45505 OH", HistoryValues.normalizeValueForTracing(json.readTree("""
        {
          "AddressType": {
            "LocationState":"OH",
            "AddressPrivateMailboxText":"72980",
            "AddressSecondaryUnitText":"LONDONDERRY",
            "LocationPostalCode":"45505",
            "LocationCityName":"SPRINGFIELD"
          }
        }""")));

    // Simple property
    assertEquals("F", HistoryValues.normalizeValueForTracing(json.readTree("{\"PersonSex\": \"F\"}")));

    // Simple element
    assertEquals("6270654339", HistoryValues.normalizeValueForTracing(Xml.parse("<id xmlns=\"\">6270654339</id>").getDocumentElement()));

    // Nested element
    assertEquals("393225353", HistoryValues.normalizeValueForTracing(Xml.parse("""
        <PersonSSNIdentification xmlns="">
          <PersonSSNIdentificationType>
            <IdentificationID>393225353</IdentificationID>
          </PersonSSNIdentificationType>
        </PersonSSNIdentification>""").getDocumentElement()));

    // should not return empty for text nodes
    assertEquals("textValue", HistoryValues.normalizeValueForTracing(Xml.newDocument().createTextNode("textValue")));
  }

  @Test
  @DisplayName("property-history.xqy")
  void propertyHistory() {
    List<String> propertyList = List.of(
        "CaseStartDate", "Address", "PersonSex", "PersonBirthDate", "PersonName", "CaseAmount",
        "PersonSSNIdentification", "Revenues", "IncidentCategoryCodeDate", "id");

    String mergedUri = firstMergedUri();
    Map<String, Object> actual = history.propertyHistory(mergedUri, List.of(), List.of());
    assertSameValues(propertyList, actual.keySet());
  }

  /** findMergedDoc in remerge.sjs: the mdm-merged document whose sm:document-uri values include all URIs. */
  private String findMergedDoc(List<String> uris) {
    for (String candidate : documents.urisInCollection(Ns.MERGED_COLL)) {
      List<String> merged = Xml.descendants(documents.get(candidate).content(), Ns.SM, "document-uri").stream()
          .map(Xml::string).toList();
      if (merged.containsAll(uris)) {
        return candidate;
      }
    }
    return null;
  }

  @Test
  @DisplayName("remerge.sjs")
  void remerge() {
    // - docs 1 and 2 get merged (done by setup)
    // - docs 3 and 4 get merged
    // - docs 1 and 2 get unmerged
    // - doc 2 and doc 3/4 get merged
    // - doc 1 shows doc 2/3/4 in history
    String doc12Uri = findMergedDoc(List.of(URI1, URI2));

    merging.saveMergeModelsByUri(List.of(URI3, URI4), options(OPTIONS_NAME));

    String doc34Uri = findMergedDoc(List.of(URI3, URI4));

    merging.rollbackMerge(doc12Uri, true);

    merging.saveMergeModelsByUri(List.of(URI2, doc34Uri), options(OPTIONS_NAME));

    // examine doc1's history; activities are in reverse chronological order (most recent first)
    List<Map<String, Object>> doc1History = activities(URI1);
    assertEquals(2, doc1History.size());
    assertEquals("merge", doc1History.get(1).get("type"));
    assertEquals("rollback", doc1History.get(0).get("type"));
    assertEquals(URI1, doc1History.get(0).get("resultUri"));
  }
}
