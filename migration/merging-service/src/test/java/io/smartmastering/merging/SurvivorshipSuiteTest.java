package io.smartmastering.merging;

import static io.smartmastering.merging.support.MlAssert.assertEqualXml;
import static io.smartmastering.merging.support.MlAssert.xml;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smartmastering.merging.merge.ObjectsEqual;
import io.smartmastering.merging.model.MergeOptions;
import io.smartmastering.merging.model.PropertyDef;
import io.smartmastering.merging.model.Source;
import io.smartmastering.merging.support.AbstractSuiteTest;
import io.smartmastering.merging.survivorship.StandardAlgorithm;
import io.smartmastering.merging.xml.Xml;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.namespace.QName;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.w3c.dom.Element;

/** Port of src/test/ml-modules/root/test/suites/survivorship. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurvivorshipSuiteTest extends AbstractSuiteTest {
  private static final QName NAME = new QName("", "name");

  @Override
  protected String suite() {
    return "survivorship";
  }

  /** suite-setup.xqy */
  @BeforeAll
  void suiteSetup() {
    optionsStore.deleteAll();
    saveOptions("sample", "sample-options.xml");
  }

  /** suite-teardown.xqy */
  @AfterAll
  void suiteTeardown() {
    optionsStore.deleteAll();
  }

  @Test
  @DisplayName("merging-get-options.xqy")
  void mergingGetOptions() {
    Element expected = xml(Xml.serialize(testFile("sample-options.xml").getDocumentElement()));

    // test getting all options
    List<MergeOptions> all = merging.getAllOptions();
    assertEquals(1, all.size());
    assertEqualXml(expected, all.get(0).root());

    // test getting options by name
    assertEqualXml(expected, merging.getOptions("sample").root());
  }

  @Test
  @DisplayName("merging-objects-equal.xqy")
  void mergingObjectsEqual() {
    Map<String, Object> map1 = map("key1", "foo", "key2", "bar");
    Map<String, Object> map2 = map("key1", "blah", "key2", "asdf");
    Map<String, Object> map3 = map("key1", "foo", "key2", "bar", "key3", "extra");
    Map<String, Object> map4 = map("key4", "foo", "key5", "bar");
    Map<String, Object> map5 = map("key1", "foo", "key2", "bar");
    Map<String, Object> map6 = map("key1", "foo", "key2", "bar", "things", List.of("1", "2"));
    Map<String, Object> map7 = map("key2", "bar", "key1", "foo", "things", List.of("1", "2"));
    Map<String, Object> map8 = map("PersonNameType", map("PersonSurName", "JONES", "PersonGivenName", "LINDSEY"));
    Map<String, Object> map9 = map("PersonNameType", map("PersonSurName", "JONES", "PersonGivenName", "LINDSEY"));

    assertTrue(ObjectsEqual.objectsEqual(map1, map5));
    assertTrue(ObjectsEqual.objectsEqual(map1, map1));
    assertFalse(ObjectsEqual.objectsEqual(map1, map2));
    assertFalse(ObjectsEqual.objectsEqual(map1, map3));
    assertFalse(ObjectsEqual.objectsEqual(map1, map4));
    assertTrue(ObjectsEqual.objectsEqual(map6, map7));
    assertTrue(ObjectsEqual.objectsEqual(map8, map9));
  }

  @Test
  @DisplayName("standard-by-length.xqy")
  void standardByLength() {
    Element spec = xml("""
        <merge property-name="name"  max-values="2" xmlns="http://marklogic.com/smart-mastering/merging">
          <length weight="8" />
          <source-weights>
            <source name="good-source" weight="1"/>
            <source name="better-source" weight="2"/>
          </source-weights>
        </merge>""");
    String now = OffsetDateTime.now().toString();
    Source source1 = new Source("good-source", now, "/content/123.xml");
    Source source2 = new Source("good-source", now, "/content/456.xml");
    Source source3 = new Source("good-source", now, "/content/789.xml");

    List<PropertyDef> wrapped = List.of(
        new PropertyDef(NAME, xml("<name>A</name>"), List.of(source1)),
        new PropertyDef(NAME, xml("<name>AA</name>"), List.of(source2)),
        new PropertyDef(NAME, xml("<name>AAA</name>"), List.of(source3)));
    List<PropertyDef> actual = StandardAlgorithm.standard(NAME, wrapped, spec);

    assertEquals(2, actual.size());
    assertEqualXml(xml("<name>AAA</name>"), (Element) actual.get(0).value());
    assertEquals(1, actual.get(0).sources().size());
    assertSame(source3, actual.get(0).sources().get(0));
    assertTrue(Xml.deepEqual(xml("<name>A</name>"), actual.get(1).value()));
    assertEquals(1, actual.get(1).sources().size());
    assertSame(source1, actual.get(1).sources().get(0));
  }

  @Test
  @DisplayName("standard-by-source.xqy")
  void standardBySource() {
    Element spec = xml("""
        <merge property-name="name"  max-values="2" xmlns="http://marklogic.com/smart-mastering/merging">
          <length weight="8" />
          <source-weights>
            <source name="good-source" weight="4"/>
            <source name="better-source" weight="6"/>
          </source-weights>
        </merge>""");
    String now = OffsetDateTime.now().toString();
    Source source1 = new Source("good-source", now, "/content/123.xml");
    Source source2 = new Source("better-source", now, "/content/456.xml");
    Source source3 = new Source("other-source", now, "/content/789.xml");

    List<PropertyDef> wrapped = List.of(
        new PropertyDef(NAME, xml("<name>Name1</name>"), List.of(source1)),
        new PropertyDef(NAME, xml("<name>Name2</name>"), List.of(source2)),
        new PropertyDef(NAME, xml("<name>Name3</name>"), List.of(source3)));
    List<PropertyDef> actual = StandardAlgorithm.standard(NAME, wrapped, spec);

    assertEquals(2, actual.size());
    assertEqualXml(xml("<name>Name2</name>"), (Element) actual.get(0).value());
    assertEquals(1, actual.get(0).sources().size());
    assertSame(source2, actual.get(0).sources().get(0));
    assertTrue(Xml.deepEqual(xml("<name>Name1</name>"), actual.get(1).value()));
    assertEquals(1, actual.get(1).sources().size());
    assertSame(source1, actual.get(1).sources().get(0));
  }

  private static Map<String, Object> map(Object... keysAndValues) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < keysAndValues.length; i += 2) {
      m.put((String) keysAndValues[i], keysAndValues[i + 1]);
    }
    return m;
  }
}
