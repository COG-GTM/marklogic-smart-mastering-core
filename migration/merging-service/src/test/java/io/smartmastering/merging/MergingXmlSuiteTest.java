package io.smartmastering.merging;

import static io.smartmastering.merging.support.MlAssert.assertEqualXml;
import static io.smartmastering.merging.support.MlAssert.assertEqualXmlKeyOrderFree;
import static io.smartmastering.merging.support.MlAssert.assertSameValues;
import static io.smartmastering.merging.support.MlAssert.xml;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.smartmastering.merging.merge.MergeEngine;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.PropertyDef;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.model.StoredDocument;
import io.smartmastering.merging.model.Triple;
import io.smartmastering.merging.support.AbstractSuiteTest;
import io.smartmastering.merging.survivorship.MergeAlgorithm;
import io.smartmastering.merging.xml.Ns;
import io.smartmastering.merging.xml.Xml;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.xml.namespace.QName;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Port of src/test/ml-modules/root/test/suites/merging-xml. One test method per original test module.
 * The large expected documents of rollback-merge.xqy and multi-merge.xqy are not copied: they are read
 * out of the original .xqy files when the test runs.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MergingXmlSuiteTest extends AbstractSuiteTest {
  // lib/lib.xqy
  private static final String DOC1 = "/source/1/doc1.xml";
  private static final String DOC2 = "/source/2/doc2.xml";
  private static final String DOC3 = "/source/3/doc3.xml";
  private static final List<String> TEST_DATA = List.of(DOC1, DOC2);
  private static final List<String> NESTED_DATA = List.of("/nested/doc1.xml", "/nested/doc2.xml");
  private static final String OPTIONS_NAME = "test-options";
  private static final String ONE_FIRST_OPTIONS = "one-first-options";
  private static final String TWO_FIRST_OPTIONS = "two-first-options";
  private static final String NESTED_OPTIONS = "nested-options";
  private static final String OPTIONS_NAME_CUST_XQY = "cust-xqy-test-options";
  private static final String OPTIONS_NAME_CUST_SJS = "cust-sjs-test-options";
  private static final String OPTIONS_NAME_CUST_TRIPS_XQY = "cust-trips-xqy-test-options";
  private static final String OPTIONS_NAME_CUST_TRIPS_SJS = "cust-trips-sjs-test-options";
  private static final String OPTIONS_NAME_PATH = "path-test-options";
  private static final String OPTIONS_NAME_WITH_DEFAULT_1 = "default-test-options-1";
  private static final String OPTIONS_NAME_WITH_DEFAULT_2 = "default-test-options-2";

  private static final String MERGING_NS = "http://marklogic.com/smart-mastering/merging";
  private static final String XS_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";

  @Autowired private TestRestTemplate rest;

  @Override
  protected String suite() {
    return "merging-xml";
  }

  /** suite-setup.xqy */
  @BeforeAll
  void suiteSetup() {
    optionsStore.deleteAll();
    deleteData();
    saveOptions(OPTIONS_NAME, "merge-options.xml");
    saveOptions(OPTIONS_NAME_CUST_XQY, "custom-xqy-merge-options.xml");
    saveOptions(OPTIONS_NAME_CUST_SJS, "custom-sjs-merge-options.xml");
    saveOptions(OPTIONS_NAME_CUST_TRIPS_XQY, "custom-xqy-triples-options.xml");
    saveOptions(OPTIONS_NAME_CUST_TRIPS_SJS, "custom-sjs-triples-options.xml");
    saveOptions(OPTIONS_NAME_PATH, "path-merge-options.xml");
    saveOptions(OPTIONS_NAME_WITH_DEFAULT_1, "merge-options-with-default-1.xml");
    saveOptions(OPTIONS_NAME_WITH_DEFAULT_2, "merge-options-with-default-2.xml");
    saveOptions(ONE_FIRST_OPTIONS, "one-first-options.xml");
    saveOptions(TWO_FIRST_OPTIONS, "two-first-options.xml");
    saveOptions(NESTED_OPTIONS, "nested-merge-options.xml");

    // The suite loads custom XQuery/SJS modules into the modules database. The service cannot run
    // them, so the same functions are registered as Java code under the same function/namespace/at.
    registry.register("customThing", MERGING_NS, "/custom-merge-xqy.xqy", MergingXmlSuiteTest::customThing);
    registry.register("customThing", "", "/custom-merge-sjs.sjs", MergingXmlSuiteTest::customThing);
    registry.register("combine", MERGING_NS, "/combine.xqy", MergingXmlSuiteTest::combine);
    registry.registerTriples("custom-trips", MERGING_NS, "/custom-triple-merge-xqy.xqy",
        (options, docs, sources, spec) -> customTrips(spec));
    registry.registerTriples("customTrips", "", "/custom-triple-merge-sjs.sjs",
        (options, docs, sources, spec) -> customTrips(spec));
  }

  /** suite-teardown.xqy */
  @AfterAll
  void suiteTeardown() {
    optionsStore.deleteAll();
  }

  /**
   * setup.xqy. doc2 is inserted before doc1: the expected results list values of doc2 before values of
   * doc1 wherever cross-document order shows, and the service orders documents by insertion.
   */
  @BeforeEach
  void setup() {
    insertContent(DOC2, "doc2.xml");
    insertContent(DOC1, "doc1.xml");
    insertContent("/nested/doc1.xml", "nested1.xml");
    insertContent("/nested/doc2.xml", "nested2.xml");
  }

  /** teardown.xqy */
  @AfterEach
  void teardown() {
    deleteData();
  }

  // --- Java ports of the custom modules in test-data ---------------------------------------------

  /** test-data/custom-merge-xqy.xqy and custom-merge-sjs.sjs. */
  private static List<PropertyDef> customThing(QName name, List<PropertyDef> properties, Element spec) {
    boolean goHigh = Xml.children(spec).stream()
        .anyMatch(c -> c.getLocalName().equals("go-high") && Xml.string(c).equals("true"));
    Comparator<PropertyDef> byValue = Comparator.comparing(p -> Xml.string(p.value()));
    List<PropertyDef> sorted = new ArrayList<>(properties);
    sorted.sort(goHigh ? byValue.reversed() : byValue);
    int max = spec.hasAttribute("max-values") ? Integer.parseInt(spec.getAttribute("max-values")) : 99;
    return sorted.subList(0, Math.min(max, sorted.size()));
  }

  /** test-data/combine.xqy: turn ("deep value 1", "deep value 2") into "deep value 12". */
  private static List<PropertyDef> combine(QName name, List<PropertyDef> properties, Element spec) {
    List<String> values = properties.stream().flatMap(p -> p.values().stream()).map(Xml::string).sorted().toList();
    StringBuilder text = new StringBuilder("deep value ");
    values.forEach(v -> text.append(v.replaceAll("[^\\d]+", "")));
    List<Source> sources = properties.stream().flatMap(p -> p.sources().stream()).toList();
    Element path = xml("<path xmlns=\"\" xmlns:has=\"has\">" + text + "</path>");
    return List.of(new PropertyDef(name, path, sources));
  }

  /** test-data/custom-triple-merge-xqy.xqy and custom-triple-merge-sjs.sjs. */
  private static List<Triple> customTrips(Element spec) {
    String someParam = Xml.children(spec).stream().filter(c -> c.getLocalName().equals("some-param"))
        .map(Xml::string).findFirst().orElseThrow();
    return List.of(Triple.literal("some-param", "is", String.valueOf(Integer.parseInt(someParam)), XS_INTEGER));
  }

  // --- helpers -----------------------------------------------------------------------------------

  private static List<PropertyDef> named(List<PropertyDef> props, String local) {
    return props.stream().filter(p -> p.name().getLocalPart().equals(local)).toList();
  }

  private static List<String> strings(List<? extends Node> nodes) {
    return nodes.stream().map(Xml::string).toList();
  }

  private static List<Element> descendantsAnyNs(Node root, String local) {
    List<Element> out = new ArrayList<>();
    for (Element c : Xml.children(root)) {
      if (c.getLocalName().equals(local)) {
        out.add(c);
      }
      out.addAll(descendantsAnyNs(c, local));
    }
    return out;
  }

  private static final Pattern XQUERY_EXPR = Pattern.compile("\\{\\$([\\w:-]+)\\}");

  /**
   * Reads the element constructor bound to {@code let $name :=} in an original test module and
   * replaces its enclosed {$variable} expressions with the given values.
   */
  private Element expectedFromXqy(String module, String name, Map<String, String> variables) {
    String source = suiteFile(module);
    int start = source.indexOf("let $" + name + " :=");
    assertTrue(start >= 0, name + " not found in " + module);
    start = source.indexOf('<', start);
    int end = source.indexOf("\n  let $", start);
    String literal = source.substring(start, end);
    Matcher m = XQUERY_EXPR.matcher(literal);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      String value = variables.get(m.group(1));
      assertNotNull(value, "no value for $" + m.group(1));
      m.appendReplacement(sb, Matcher.quoteReplacement(value));
    }
    m.appendTail(sb);
    // the prefixes declared in the prolog of the test module
    Element wrapper = xml("<w xmlns:es=\"" + Ns.ES + "\" xmlns:sm=\"" + Ns.SM + "\" xmlns:sem=\"" + Ns.SEM + "\">" + sb + "</w>");
    return Xml.children(wrapper).get(0);
  }

  private static String sourceDateTime(Element mergedDoc, String sourceName) {
    return Xml.descendants(mergedDoc, Ns.SM, "source").stream()
        .filter(s -> sourceName.equals(Xml.string(Xml.child(s, Ns.SM, "name"))))
        .map(s -> Xml.string(Xml.child(s, Ns.SM, "dateTime"))).findFirst().orElseThrow();
  }

  private static String lastMerge(Element mergedDoc, String uri) {
    return Xml.descendants(mergedDoc, Ns.SM, "document-uri").stream()
        .filter(d -> uri.equals(Xml.string(d))).map(d -> d.getAttribute("last-merge")).findFirst().orElseThrow();
  }

  private void assertExpectedDocument(String module, Map<String, String> variables, Element mergedDoc) {
    // sm:id, sm:merges, sm:sources and sm:merge-options are compared in place. The headers after them are
    // written in map:keys() order by MarkLogic, so only their order per element name is compared.
    assertEqualXmlKeyOrderFree(expectedFromXqy(module, "expected-headers", variables), child(mergedDoc, Ns.ES, "headers"), 4);
    assertEqualXml(expectedFromXqy(module, "expected-triples", variables), child(mergedDoc, Ns.ES, "triples"));
    assertEqualXml(expectedFromXqy(module, "expected-instance", variables), child(mergedDoc, Ns.ES, "instance"));
  }

  // --- tests -------------------------------------------------------------------------------------

  @Test
  @DisplayName("build-final-properties.xqy")
  void buildFinalProperties() {
    List<StoredDocument> docs = docs(TEST_DATA);
    MergeOptions mergeOptions = options(OPTIONS_NAME);
    List<Source> sources = engine.getSources(docs, mergeOptions);
    List<Element> instances = engine.getInstances(docs);
    List<PropertyDef> actual = engine.buildFinalProperties(mergeOptions, instances, docs, sources);

    List<PropertyDef> personName = named(actual, "PersonName");
    List<PropertyDef> personSex = named(actual, "PersonSex");
    // The revenue property is in only one of the documents. Make sure the attributed source is correct.
    List<PropertyDef> revenues = named(actual, "Revenues");
    // Both docs have the same value for the CaseAmount property.
    List<PropertyDef> caseAmount = named(actual, "CaseAmount");
    // The docs have different values for the id property.
    List<PropertyDef> ids = named(actual, "id");

    assertEquals(1, personName.size());
    assertEqualXml(xml("""
        <PersonName>
          <PersonNameType>
            <PersonSurName>JONES</PersonSurName>
            <PersonGivenName>LINDSEY</PersonGivenName>
          </PersonNameType>
        </PersonName>"""), (Element) personName.get(0).value());

    assertEquals(1, personSex.size());
    assertEqualXml(xml("<PersonSex>F</PersonSex>"), (Element) personSex.get(0).value());

    assertEquals(2, revenues.size());
    PropertyDef revenue = revenues.get(0);
    List<String> revenueSources = revenue.sources().stream().map(Source::name).toList();
    Element revenueValue = Xml.path(revenue.value(), "", "RevenuesType", "Revenue").get(0);
    assertTrue((revenueSources.contains("SOURCE1") && Xml.deepEqual(revenueValue, xml("<Revenue/>")))
        || (revenueSources.contains("SOURCE2") && Xml.deepEqual(revenueValue, xml("<Revenue>4332</Revenue>"))));

    assertEquals(1, caseAmount.size());
    assertEquals(2, caseAmount.get(0).sources().size());
    assertTrue(Xml.deepEqual(xml("<CaseAmount>1287.9</CaseAmount>"), caseAmount.get(0).value()));

    assertEquals(2, ids.size());
    PropertyDef id = ids.get(0);
    List<String> idSources = id.sources().stream().map(Source::name).toList();
    assertTrue((idSources.contains("SOURCE1") && Xml.deepEqual(id.value(), xml("<id>6986792174</id>")))
        || (idSources.contains("SOURCE2") && Xml.deepEqual(id.value(), xml("<id>6270654339</id>"))));
  }

  @Test
  @Disabled("Not reproduced: needs process:process-match-and-merge (matcher), which is outside the migrated services")
  @DisplayName("custom-sjs-action.xqy")
  void customSjsAction() {}

  @Test
  @Disabled("Not reproduced: needs process:process-match-and-merge (matcher), which is outside the migrated services")
  @DisplayName("custom-xqy-action.xqy")
  void customXqyAction() {}

  private void customAlgorithm(String optionsName) {
    Element mergedDoc = merging.saveMergeModelsByUri(TEST_DATA, options(optionsName));
    // verify that the docs were merged and that the higher # survived
    assertNotNull(mergedDoc);
    List<Element> customThings = descendantsAnyNs(mergedDoc, "CustomThing");
    assertEquals(1, customThings.size());
    assertEquals(2, Integer.parseInt(Xml.string(customThings.get(0))));
  }

  @Test
  @DisplayName("custom-sjs-algorithm.xqy")
  void customSjsAlgorithm() {
    customAlgorithm(OPTIONS_NAME_CUST_SJS);
  }

  @Test
  @DisplayName("custom-xqy-algorithm.xqy")
  void customXqyAlgorithm() {
    customAlgorithm(OPTIONS_NAME_CUST_XQY);
  }

  private void customTriples(String optionsName) {
    Element mergedDoc = merging.saveMergeModelsByUri(TEST_DATA, options(optionsName));
    assertNotNull(mergedDoc);
    List<Element> triples = descendantsAnyNs(mergedDoc, "triples").stream()
        .flatMap(t -> Xml.children(t, Ns.SEM, "triple").stream()).toList();
    assertEquals(1, triples.size());
    List<Element> someParam = triples.stream()
        .filter(t -> "some-param".equals(Xml.string(Xml.child(t, Ns.SEM, "subject")))).toList();
    assertEquals(1, someParam.size());
    assertEquals(3, Integer.parseInt(Xml.string(Xml.child(someParam.get(0), Ns.SEM, "object"))));
  }

  @Test
  @DisplayName("custom-sjs-triples.xqy")
  void customSjsTriples() {
    customTriples(OPTIONS_NAME_CUST_TRIPS_SJS);
  }

  @Test
  @DisplayName("custom-xqy-triples.xqy")
  void customXqyTriples() {
    customTriples(OPTIONS_NAME_CUST_TRIPS_XQY);
  }

  @Test
  @DisplayName("custom-std-alg-timestamp.xqy")
  void customStdAlgTimestamp() {
    List<StoredDocument> docs = docs(TEST_DATA);
    for (String[] c : new String[][] {{ONE_FIRST_OPTIONS, "1"}, {TWO_FIRST_OPTIONS, "2"}}) {
      MergeOptions mergeOptions = options(c[0]);
      List<Source> sources = engine.getSources(docs, mergeOptions);
      List<Element> instances = engine.getInstances(docs);
      List<PropertyDef> actual = engine.buildFinalProperties(mergeOptions, instances, docs, sources);
      List<PropertyDef> onlyOne = named(actual, "OnlyOne");
      assertEquals(1, onlyOne.size(), c[0]);
      assertEquals(1, onlyOne.get(0).sources().size(), c[0]);
      assertEquals(c[1], Xml.string(onlyOne.get(0).value()), c[0]);
    }
  }

  @Test
  @DisplayName("get-instances.xqy")
  void getInstances() {
    List<Element> actual = engine.getInstances(docs(TEST_DATA));
    assertEquals(2, actual.size());
    assertEquals(new QName("", "PersonType"), Xml.qname(actual.get(0)));
    assertEquals(new QName("", "PersonType"), Xml.qname(actual.get(1)));
  }

  private void assertRawValues(List<PropertyDef> actual, QName name, String value1, String value2) {
    assertEquals(2, actual.size());
    for (PropertyDef act : actual) {
      String srcName = act.sources().get(0).name();
      if (srcName.equals("SOURCE1")) {
        assertEqualXml(xml(value1), (Element) act.value());
      } else if (srcName.equals("SOURCE2")) {
        assertEqualXml(xml(value2), (Element) act.value());
      } else {
        fail("invalid source: " + srcName);
      }
    }
    assertTrue(Xml.sameName(name, actual.get(0).name()));
    assertTrue(Xml.sameName(name, actual.get(1).name()));
  }

  @Test
  @DisplayName("get-raw-values.xqy")
  void getRawValues() {
    Element options = options(OPTIONS_NAME_PATH).root();
    Map<String, Element> props = Xml.path(options, MERGING_NS, "property-defs", "property").stream()
        .collect(Collectors.toMap(p -> p.getAttribute("name"), p -> p));
    List<StoredDocument> docs = docs(TEST_DATA);
    List<Source> sources = engine.getSources(docs, options(OPTIONS_NAME_PATH));

    assertRawValues(engine.getRawValues(docs, props.get("shallow"), sources, Map.of()), new QName("", "shallow"),
        "<shallow xmlns=\"\">shallow value 1</shallow>", "<shallow xmlns=\"\">shallow value 2</shallow>");

    assertRawValues(
        engine.getRawValues(docs, props.get("deep"), sources, Map.of("es", Ns.ES, "has", "has")),
        new QName("", "path"),
        "<path xmlns=\"\">deep value 1</path>", "<path xmlns=\"\">deep value 2</path>");

    assertRawValues(
        engine.getRawValues(docs, props.get("endswithns"), sources,
            Map.of("es", Ns.ES, "has", "has", "endswith", "endswith")),
        new QName("endswith", "ns"),
        "<endswith:ns xmlns:endswith=\"endswith\">endswith value 1</endswith:ns>",
        "<endswith:ns xmlns:endswith=\"endswith\">endswith value 2</endswith:ns>");
  }

  @Test
  @DisplayName("map-to-xml.xqy")
  void mapToXml() {
    Source source1 = new Source("SOURCE1", "2018-04-26T16:40:02.1386Z", DOC1);
    Source source2 = new Source("SOURCE2", "2018-04-26T16:40:16.760311Z", DOC2);

    Map<String, Object> path = new LinkedHashMap<>();
    path.put("sources", List.of(source2, source1));
    path.put("values", xml("<path xmlns=\"\" xmlns:has=\"has\">deep value 21</path>"));
    Map<String, Object> custom = new LinkedHashMap<>();
    custom.put("unconfigured", List.of(
        xml("<unconfigured xmlns=\"\" xmlns:has=\"has\">unconfigured value 2b</unconfigured>"),
        xml("<unconfigured xmlns=\"\" xmlns:has=\"has\">unconfigured value 1b</unconfigured>")));
    custom.put("this", Map.of("has:a", Map.of("deep", Map.of("path", path))));
    Map<String, Object> shallow = new LinkedHashMap<>();
    shallow.put("sources", source1);
    shallow.put("values", xml("<shallow xmlns=\"\">shallow value 1</shallow>"));
    shallow.put("name", "shallow");
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("custom", custom);
    m.put("shallow", shallow);
    m.put("{http://marklogic.com/entity-services}unconfigured", List.of(
        xml("<unconfigured xmlns=\"http://marklogic.com/entity-services\">unconfigured value 2a</unconfigured>"),
        xml("<unconfigured xmlns=\"http://marklogic.com/entity-services\">unconfigured value 1a</unconfigured>")));

    Element parent = Xml.element(new QName("", "result"));
    MergeEngine.mapToXml(parent, Map.of("has", "has"), m);
    List<Element> actual = Xml.children(parent);

    List<Element> unconfigured = actual.stream().filter(e -> Xml.qname(e).equals(new QName(Ns.ES, "unconfigured"))).toList();
    List<Element> shallowOut = actual.stream().filter(e -> Xml.qname(e).equals(new QName("", "shallow"))).toList();
    assertEquals(2, unconfigured.size());
    assertSameValues(List.of("unconfigured value 1a", "unconfigured value 2a"), strings(unconfigured));
    assertEquals(1, shallowOut.size());
    assertEquals("shallow value 1", Xml.string(shallowOut.get(0)));
  }

  @Test
  @DisplayName("merge-by-path.xqy")
  void mergeByPath() {
    Element mergedDoc = merging.saveMergeModelsByUri(TEST_DATA, options(OPTIONS_NAME_PATH));
    Element headers = child(mergedDoc, Ns.ES, "headers");

    assertEquals(List.of("shallow value 1"), strings(Xml.children(headers, "", "shallow")));
    List<Element> deep = Xml.path(headers, "", "custom", "this").stream()
        .flatMap(t -> Xml.children(t, "has", "a").stream())
        .flatMap(a -> Xml.path(a, "", "deep", "path").stream()).toList();
    assertEquals(List.of("deep value 12"), strings(deep));
    assertSameValues(List.of("unconfigured value 1a", "unconfigured value 2a"),
        strings(Xml.children(headers, Ns.ES, "unconfigured")));
    assertSameValues(List.of("unconfigured value 1b", "unconfigured value 2b"),
        strings(Xml.path(headers, "", "custom", "unconfigured")));
  }

  @Test
  @DisplayName("merge-deeply-nested.xqy")
  @SuppressWarnings("unchecked")
  void mergeDeeplyNested() {
    Element mergedDoc = merging.saveMergeModelsByUri(NESTED_DATA, options(NESTED_OPTIONS));
    Element top = Xml.child(child(mergedDoc, Ns.ES, "instance"), "", "TopProperty");
    assertNotNull(top);
    List<Element> evenLower = Xml.children(top, "nested", "LowerProperty1").stream()
        .flatMap(l -> Xml.children(l, "", "EvenLowerProperty").stream()).toList();
    assertEquals(1, evenLower.size());
    assertEquals(List.of("another string"), strings(Xml.children(evenLower.get(0), "", "LowestProperty1")));
    assertEquals(List.of("some string"), strings(Xml.children(evenLower.get(0), "", "LowestProperty2")));
    assertEquals(List.of("another string"), strings(Xml.children(evenLower.get(0), "", "LowestProperty3")));
    assertEquals(List.of("123"), strings(Xml.path(top, "", "EntityReference", "PropValue")));

    String mergedUri = firstMergedUri();
    Map<String, Object> propHistory = history.propertyHistory(mergedUri, List.of(), List.of());
    String clarkPath = "{http://marklogic.com/entity-services}envelope/{http://marklogic.com/entity-services}instance/"
        + "TopProperty/{nested}LowerProperty1/EvenLowerProperty/LowestProperty1";
    assertNotNull(propHistory.get(clarkPath));
    Map<String, Object> byValue = (Map<String, Object>) propHistory.get(clarkPath);
    Map<String, Object> entry = (Map<String, Object>) byValue.get("another string");
    Map<String, Object> details = (Map<String, Object>) entry.get("details");
    assertEquals("/nested/doc2.xml", details.get("sourceLocation"));
  }

  @Test
  @DisplayName("merge-triples.xqy")
  void mergeTriples() {
    Element mergedDoc = merging.saveMergeModelsByUri(TEST_DATA, options(OPTIONS_NAME));
    // each source doc has three triples, but one of each has the same s/p/o.
    assertEquals(5, Xml.children(child(mergedDoc, Ns.ES, "triples")).size());
  }

  @Test
  @DisplayName("multi-merge.xqy")
  void multiMerge() {
    long telemetryCount = metrics.usageCount();
    insertContent(DOC3, "doc3.xml");

    // Merge a couple documents
    merging.saveMergeModelsByUri(TEST_DATA, options(OPTIONS_NAME));
    String mergedUri = firstMergedUri();
    List<String> secondMergeUris = List.of(DOC3, mergedUri);
    Element mergedDoc = merging.saveMergeModelsByUri(secondMergeUris, options(OPTIONS_NAME));

    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("smid", Xml.string(Xml.path(mergedDoc, Ns.ES, "headers").stream()
        .flatMap(h -> Xml.children(h, Ns.SM, "id").stream()).findFirst().orElseThrow()));
    vars.put("s1-dt", sourceDateTime(mergedDoc, "SOURCE1"));
    vars.put("s2-dt", sourceDateTime(mergedDoc, "SOURCE2"));
    vars.put("s3-dt", sourceDateTime(mergedDoc, "SOURCE3"));
    vars.put("merged-merged-dt", lastMerge(mergedDoc, mergedUri));
    vars.put("s1-merged-dt", lastMerge(mergedDoc, DOC1));
    vars.put("s2-merged-dt", lastMerge(mergedDoc, DOC2));
    vars.put("s3-merged-dt", lastMerge(mergedDoc, DOC3));
    vars.put("merged-uri", mergedUri);
    vars.put("lib:OPTIONS-NAME", OPTIONS_NAME);
    assertExpectedDocument("multi-merge.xqy", vars, mergedDoc);

    String secondMergedUri = Ns.MERGED_DIR + vars.get("smid") + ".xml";
    // At this point, there should be no blocks
    TEST_DATA.forEach(uri -> assertTrue(triples.getBlocks(uri).isEmpty()));
    merging.rollbackMerge(secondMergedUri, true);
    // And now there should be blocks
    secondMergeUris.forEach(uri -> assertFalse(triples.getBlocks(uri).isEmpty()));
    // 2 merges
    assertEquals(telemetryCount + 2, metrics.usageCount());
  }

  @Test
  @DisplayName("rollback-merge.xqy")
  void rollbackMerge() {
    long telemetryCount = metrics.usageCount();
    // Merge a couple documents
    Element mergedDoc = merging.saveMergeModelsByUri(TEST_DATA, options(OPTIONS_NAME));

    Map<String, String> vars = new LinkedHashMap<>();
    vars.put("smid", Xml.string(Xml.child(child(mergedDoc, Ns.ES, "headers"), Ns.SM, "id")));
    vars.put("s1-dt", sourceDateTime(mergedDoc, "SOURCE1"));
    vars.put("s2-dt", sourceDateTime(mergedDoc, "SOURCE2"));
    vars.put("s1-merged-dt", lastMerge(mergedDoc, DOC1));
    vars.put("s2-merged-dt", lastMerge(mergedDoc, DOC2));
    vars.put("lib:OPTIONS-NAME", OPTIONS_NAME);
    assertExpectedDocument("rollback-merge.xqy", vars, mergedDoc);

    String mergedUri = Ns.MERGED_DIR + vars.get("smid") + ".xml";
    // At this point, there should be no blocks
    TEST_DATA.forEach(uri -> assertTrue(triples.getBlocks(uri).isEmpty()));
    merging.rollbackMerge(mergedUri, true);
    // And now there should be blocks
    TEST_DATA.forEach(uri -> assertFalse(triples.getBlocks(uri).isEmpty()));
    assertEquals(telemetryCount + 1, metrics.usageCount());
  }

  private ResponseEntity<String> post(String query) {
    return rest.postForEntity(URI.create(rest.getRootUri() + "/v1/resources/sm-merge?" + query), null, String.class);
  }

  private static List<String> mergedDocumentUris(Element envelope) {
    return strings(Xml.path(envelope, Ns.ES, "headers").stream()
        .flatMap(h -> Xml.path(h, Ns.SM, "merges", "document-uri").stream()).toList());
  }

  /** Stands in for the /v1/qbe search for sm:id in sm-merge.xqy: how many stored documents carry this sm:id. */
  private int documentsWithSmId(String id) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM documents WHERE (xpath('//sm:id/text()', content, ARRAY[ARRAY['sm', ?]]))::text[] @> ARRAY[?::text]",
        Integer.class, Ns.SM, id);
  }

  @Test
  @DisplayName("sm-merge.xqy")
  void smMerge() {
    String uriParam = TEST_DATA.stream().map(u -> "rs:uri=" + u).collect(Collectors.joining("&"));
    String optParam = "rs:options=" + OPTIONS_NAME;

    // Try a preview and verify that we get back a merged document
    ResponseEntity<String> actual = post(uriParam + "&" + optParam + "&rs:preview=true");
    assertEquals(200, actual.getStatusCode().value());
    Element envelope = Xml.parse(actual.getBody()).getDocumentElement();
    assertSameValues(TEST_DATA, mergedDocumentUris(envelope));
    Element mergedId = Xml.child(child(envelope, Ns.ES, "headers"), Ns.SM, "id");
    assertNotNull(mergedId);
    // Verify that the merged document did not get inserted
    assertEquals(0, documentsWithSmId(Xml.string(mergedId)));

    // This time actually merge the documents (default behavior)
    actual = post(uriParam + "&" + optParam);
    assertEquals(200, actual.getStatusCode().value());
    envelope = Xml.parse(actual.getBody()).getDocumentElement();
    assertSameValues(TEST_DATA, mergedDocumentUris(envelope));
    mergedId = Xml.child(child(envelope, Ns.ES, "headers"), Ns.SM, "id");
    // Verify that the merged document did get inserted
    assertEquals(1, documentsWithSmId(Xml.string(mergedId)));
  }

  @Test
  @DisplayName("sm-merge-strategy.sjs")
  void smMergeStrategy() {
    List<String> uris = TEST_DATA.stream().sorted().toList();
    String uriParam = uris.stream().map(u -> "rs:uri=" + URLEncoder.encode(u, StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
    for (String[] c : new String[][] {{OPTIONS_NAME_WITH_DEFAULT_1, "OH"}, {OPTIONS_NAME_WITH_DEFAULT_2, "PA"}}) {
      ResponseEntity<String> resp = post(uriParam + "&rs:options=" + c[0] + "&rs:preview=true");
      assertEquals(200, resp.getStatusCode().value());
      Element body = Xml.parse(resp.getBody()).getDocumentElement();
      assertSameValues(uris, mergedDocumentUris(body));
      List<Element> states = Xml.path(child(body, Ns.ES, "instance"), "",
          "MDM", "Person", "PersonType", "Address", "AddressType", "LocationState");
      assertSameValues(List.of(c[1]), strings(states));
    }
  }
}
