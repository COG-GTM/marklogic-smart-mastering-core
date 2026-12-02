package schemadiscovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static schemadiscovery.Fixtures.json;
import static schemadiscovery.Fixtures.xml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import schemadiscovery.decide.DecisionProposer;
import schemadiscovery.decide.Decisions;
import schemadiscovery.profile.CorpusConfig;
import schemadiscovery.profile.CorpusReader;
import schemadiscovery.profile.ProfileMarkdown;
import schemadiscovery.profile.ProfileReport;
import schemadiscovery.profile.ProfileReport.Ambiguity;
import schemadiscovery.profile.ProfileReport.CollectionProfile;
import schemadiscovery.profile.ProfileReport.FieldProfile;
import schemadiscovery.profile.Profiler;
import schemadiscovery.synthetic.SyntheticCorpusGenerator;

class ProfilerTest {

  private static CollectionProfile profile(List<String> roots, schemadiscovery.profile.SourceDoc... docs) {
    return Profiler.profileCollection("t", roots, List.of(docs));
  }

  @Test
  void reportsTypesPresenceCardinalityAndTypeConflictWithEvidence() {
    CollectionProfile p = profile(List.of("/r"),
        json("1.json", "{\"r\":{\"a\":1,\"b\":\"x\"}}"),
        json("2.json", "{\"r\":{\"a\":\"two\"}}"),
        xml("3.xml", "<r><a>3</a><b>y</b></r>"),
        json("4.json", "{\"r\":{\"a\":null,\"b\":[\"p\",\"q\"]}}"));

    assertThat(p.recordsProfiled()).isEqualTo(4);
    FieldProfile a = p.field("a");
    assertThat(a.documentsPresent()).isEqualTo(4);
    assertThat(a.presenceRate()).isEqualTo(1.0);
    assertThat(a.cardinality()).isEqualTo("1");
    assertThat(a.types()).containsOnly(
        Map.entry("integer", 1), Map.entry("string", 1), Map.entry("string(integer)", 1), Map.entry("null", 1));
    assertThat(a.classification()).isEqualTo(ProfileReport.SEMI_STRUCTURED);
    Ambiguity conflict = a.ambiguity(Profiler.TYPE_CONFLICT);
    assertThat(conflict.severity()).isEqualTo(Profiler.WARN);
    assertThat(conflict.detail()).contains("integer x2").contains("string x1");
    assertThat(conflict.evidence()).extracting(ProfileReport.Evidence::uri).containsExactly("1.json", "2.json");
    assertThat(a.has(Profiler.NULLABLE)).isTrue();
    assertThat(a.examples()).containsExactly("1", "two", "3");

    FieldProfile b = p.field("b");
    assertThat(b.documentsPresent()).isEqualTo(3);
    assertThat(b.presenceRate()).isEqualTo(0.75);
    assertThat(b.cardinality()).isEqualTo("0..n");
    assertThat(b.jsonArrayDocuments()).isEqualTo(1);
    assertThat(b.ambiguity(Profiler.OPTIONAL).detail()).isEqualTo("present in 3 of 4 records");
    assertThat(b.ambiguity(Profiler.SCALAR_VS_ARRAY).detail()).isEqualTo("JSON array in 1 documents, single value in 1");
  }

  @Test
  void cleanSingleTypedFieldIsStructured() {
    CollectionProfile p = profile(List.of(),
        json("1.json", "{\"code\":\"AB-1\",\"n\":4}"),
        json("2.json", "{\"code\":\"CD-2\",\"n\":5}"));
    assertThat(p.field("/code").classification()).isEqualTo(ProfileReport.STRUCTURED);
    assertThat(p.field("/code").ambiguities()).isEmpty();
    assertThat(p.field("/code").formats()).containsOnly(Map.entry("A(2)-9", 2));
    assertThat(p.field("/n").types()).containsOnly(Map.entry("integer", 2));
    assertThat(p.fieldsByClassification()).containsEntry(ProfileReport.STRUCTURED, 2);
  }

  @Test
  void freeTextAndMixedContentAreUnstructured() {
    CollectionProfile p = profile(List.of("/r"),
        json("1.json", "{\"r\":{\"note\":\"The valve was replaced and then tested twice under load.\"}}"),
        xml("2.xml", "<r><note>The <part>valve</part> was replaced and then tested twice.</note></r>"));
    FieldProfile note = p.field("note");
    assertThat(note.classification()).isEqualTo(ProfileReport.UNSTRUCTURED);
    assertThat(note.types()).containsOnly(Map.entry("text", 1), Map.entry("mixed", 1));
    Ambiguity mixed = note.ambiguity(Profiler.MIXED_CONTENT);
    assertThat(mixed.detail()).startsWith("1 of 2 occurrences");
    assertThat(mixed.evidence().get(0).uri()).isEqualTo("2.xml");
    assertThat(mixed.evidence().get(0).value()).contains("The valve was replaced");
    // text with and without markup is one finding, not also a type conflict
    assertThat(note.has(Profiler.TYPE_CONFLICT)).isFalse();
    assertThat(p.field("note/part").ambiguity(Profiler.XML_VS_JSON).detail())
        .isEqualTo("path exists only in XML documents (JSON 0/1, XML 1/1)");
  }

  @Test
  void inconsistentDatesAreCountedByFormatAndDayMonthOrder() {
    CollectionProfile p = profile(List.of(),
        json("1.json", "{\"d\":\"2024-03-05\"}"),
        json("2.json", "{\"d\":\"20240305\"}"),
        json("3.json", "{\"d\":\"5 Mar 2024\"}"),
        json("4.json", "{\"d\":\"03/25/2024\"}"),
        json("5.json", "{\"d\":\"25/03/2024\"}"),
        json("6.json", "{\"d\":\"03/05/2024\"}"));
    FieldProfile d = p.field("/d");
    assertThat(d.types()).containsOnly(Map.entry("string(date)", 6));
    assertThat(d.formats()).containsOnly(Map.entry("yyyy-MM-dd", 1), Map.entry("yyyyMMdd", 1),
        Map.entry("d MMM yyyy", 1), Map.entry("slash", 3));
    assertThat(d.has(Profiler.DATE_FORMAT_CONFLICT)).isTrue();
    assertThat(d.ambiguity(Profiler.DAY_MONTH_ORDER).detail())
        .isEqualTo("slash dates: 1 only valid month-first, 1 only valid day-first, 1 valid either way");
    assertThat(d.classification()).isEqualTo(ProfileReport.SEMI_STRUCTURED);
  }

  @Test
  void digitsThatCouldBeDatesAndLeadingZerosAreFlagged() {
    CollectionProfile p = profile(List.of(),
        xml("1.xml", "<r><born>19801001</born><zip>45505</zip><ref>19801001</ref></r>"),
        xml("2.xml", "<r><born>20170305</born><zip>04101</zip><ref>73777777</ref></r>"));
    assertThat(p.field("/r/born").ambiguity(Profiler.DIGITS_OR_DATE).severity()).isEqualTo(Profiler.INFO);
    assertThat(p.field("/r/ref").ambiguity(Profiler.DIGITS_OR_DATE).severity()).isEqualTo(Profiler.WARN);
    // "04101" is not an integer: a number would lose the zero
    assertThat(p.field("/r/zip").types()).containsOnly(Map.entry("string(integer)", 1), Map.entry("string", 1));
    assertThat(p.field("/r/zip").ambiguity(Profiler.TYPE_CONFLICT).evidence())
        .extracting(ProfileReport.Evidence::value).containsExactly("\"45505\"", "\"04101\"");
  }

  @Test
  void xmlAndJsonDifferencesAreExplicit() {
    CollectionProfile p = profile(List.of("/r"),
        json("1.json", "{\"r\":{\"amount\":12.5,\"sev\":3,\"flag\":true,\"id\":\"A\"}}"),
        json("2.json", "{\"r\":{\"amount\":7.25,\"sev\":\"4\",\"flag\":false,\"id\":\"B\"}}"),
        xml("3.xml", "<r id=\"C\"><amount>9.75</amount><sev>2</sev><flag>yes</flag></r>"));
    Ambiguity amount = p.field("amount").ambiguity(Profiler.XML_VS_JSON);
    assertThat(amount.severity()).isEqualTo(Profiler.INFO);
    assertThat(amount.detail()).isEqualTo("JSON declares [decimal] natively; XML carries the same values as untyped text");
    assertThat(p.field("amount").classification()).isEqualTo(ProfileReport.STRUCTURED);

    assertThat(p.field("sev").ambiguity(Profiler.REPRESENTATION_CONFLICT).detail())
        .isEqualTo("JSON writes integer natively 1 times and as a quoted string 1 times");
    assertThat(p.field("flag").ambiguity(Profiler.XML_VS_JSON).detail())
        .isEqualTo("JSON carries [boolean], XML carries [string]");
    assertThat(p.field("id").ambiguity(Profiler.XML_VS_JSON).detail())
        .isEqualTo("path exists only in JSON documents (JSON 2/2, XML 0/1)");
    assertThat(p.field("@id").ambiguity(Profiler.XML_VS_JSON).detail())
        .isEqualTo("path exists only in XML documents (JSON 0/2, XML 1/1)");
  }

  @Test
  void rootShapesNamespacesAndRootSpecificFieldsAreReported() {
    CollectionProfile p = profile(List.of("/env/rec", "/rec"),
        xml("1.xml", "<env xmlns=\"urn:a\"><rec><name>N1</name><alias>X</alias></rec></env>"),
        xml("2.xml", "<rec><name>N2</name></rec>"),
        xml("3.xml", "<other><name>N3</name></other>"));
    assertThat(p.rootShapes()).extracting(ProfileReport.RootShape::root).containsExactly("/env", "/rec", "/other");
    assertThat(p.recordsProfiled()).isEqualTo(2);
    assertThat(p.notProfiled()).singleElement().satisfies(s -> {
      assertThat(s.uri()).isEqualTo("3.xml");
      assertThat(s.reason()).isEqualTo("NO_RECORD_ROOT");
    });
    assertThat(p.field("name").namespaces()).containsExactly("(none)", "urn:a");
    assertThat(p.field("name").has(Profiler.NAMESPACE_VARIANT)).isTrue();
    assertThat(p.field("alias").ambiguity(Profiler.ROOT_SPECIFIC).detail()).startsWith("only in records rooted at /env/rec (1 of 1)");
    assertThat(p.field("name").has(Profiler.ROOT_SPECIFIC)).isFalse();
  }

  @Test
  void valuesRepeatedInOnlySomeRecordsAreFlagged() {
    CollectionProfile p = profile(List.of("/r"),
        xml("1.xml", "<r><addr><state>OH</state></addr></r>"),
        xml("2.xml", "<r><addr><state>OH</state><state>TX</state></addr></r>"),
        xml("3.xml", "<r><addr><state>MD</state></addr><addr><state>PA</state></addr></r>"),
        xml("4.xml", "<r><addr><state>MD</state></addr></r>"));
    FieldProfile state = p.field("addr/state");
    assertThat(state.cardinality()).isEqualTo("1..n");
    assertThat(state.classification()).isEqualTo(ProfileReport.SEMI_STRUCTURED);
    Ambiguity multi = state.ambiguity(Profiler.MULTI_VALUED);
    assertThat(multi.severity()).isEqualTo(Profiler.WARN);
    assertThat(multi.detail()).isEqualTo("more than one value in 2 of the 4 records that have it, exactly one in the rest");
    assertThat(multi.evidence().get(0).uri()).isEqualTo("2.xml");
  }

  @Test
  void unparseableDocumentsAreReportedNotDropped() {
    CollectionProfile p = profile(List.of(),
        json("ok.json", "{\"a\":1}"),
        json("bad.json", "{\"a\":"),
        xml("bad.xml", "<a><b></a>"));
    assertThat(p.documents()).isEqualTo(3);
    assertThat(p.recordsProfiled()).isEqualTo(1);
    assertThat(p.notProfiled()).extracting(ProfileReport.Skipped::uri).containsExactly("bad.json", "bad.xml");
    assertThat(p.notProfiled()).allMatch(s -> s.reason().equals("PARSE_ERROR"));
  }

  @Test
  void pathThatOnlyEverHoldsEmptyArraysIsProfiledWithoutEvidence() {
    CollectionProfile p = profile(List.of("/r"),
        json("1.json", "{\"r\":{\"a\":1,\"tags\":[]}}"),
        xml("2.xml", "<r><a>2</a></r>"));
    FieldProfile tags = p.field("tags");
    assertThat(tags.documentsPresent()).isEqualTo(1);
    assertThat(tags.occurrences()).isZero();
    assertThat(tags.ambiguity(Profiler.XML_VS_JSON).evidence()).isEmpty();
  }

  @Test
  void withoutRecordRootsTheDraftCoversEveryFieldAndBooleansAreNotTypedAsText() {
    CollectionProfile p = profile(List.of(),
        json("1.json", "{\"code\":\"AB-1\",\"active\":true}"),
        json("2.json", "{\"code\":\"CD-2\",\"active\":false}"));
    Decisions.Entity draft = DecisionProposer.propose(new ProfileReport("c", false, null, List.of(p))).entity("t");
    assertThat(draft.field("code").role()).isEqualTo(Decisions.COLUMN);
    assertThat(draft.field("code").paths()).containsExactly("/code");
    // there is no boolean column type, and a text column would reject true/false
    assertThat(draft.field("active").role()).isEqualTo(Decisions.JSONB);
  }

  @Test
  void draftNeverUsesAReservedFieldName() {
    CollectionProfile p = profile(List.of("/r"),
        json("1.json", "{\"r\":{\"doc_id\":\"A-1\"}}"), json("2.json", "{\"r\":{\"doc_id\":\"B-2\"}}"));
    Decisions draft = DecisionProposer.propose(new ProfileReport("c", false, null, List.of(p)));
    draft.validate();
    assertThat(draft.entity("t").fields()).extracting(Decisions.Field::paths).containsExactly(List.of("doc_id"));
  }

  @Test
  void fileNameWithBackslashesIsReadAsItselfNotAsAPathOutsideTheCorpus(@org.junit.jupiter.api.io.TempDir Path tmp)
      throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(java.io.File.separatorChar == '/');
    Path base = Files.createDirectory(tmp.resolve("corpus"));
    Files.writeString(tmp.resolve("outside.json"), "{\"outside\":true}");
    Files.writeString(base.resolve("..\\outside.json"), "{\"inside\":true}");
    List<schemadiscovery.profile.SourceDoc> docs =
        CorpusReader.read(base, new CorpusConfig.Collection("c", List.of("*.json"), null, null));
    assertThat(docs).hasSize(1);
    assertThat(new String(docs.get(0).bytes())).isEqualTo("{\"inside\":true}");
    assertThat(docs.get(0).uri()).isEqualTo("..\\outside.json");
  }

  @Test
  void caseVariantsAndNeverValuedFields() {
    CollectionProfile p = profile(List.of(),
        json("1.json", "{\"status\":\"open\",\"x\":null}"),
        json("2.json", "{\"status\":\"Open\",\"x\":\"\"}"));
    assertThat(p.field("/status").ambiguity(Profiler.CASE_VARIANTS).detail()).contains("Open / open");
    assertThat(p.field("/x").has(Profiler.NEVER_VALUED)).isTrue();
  }

  // ---- the two real corpora --------------------------------------------------------------

  private static ProfileReport profileCorpus(Path corpusFile) {
    CorpusConfig config = CorpusReader.readConfig(corpusFile);
    return Profiler.profile(config, CorpusReader.baseDir(corpusFile, config));
  }

  @Test
  void committedSyntheticCorpusIsExactlyWhatTheGeneratorWrites() throws Exception {
    Path dir = Fixtures.MODULE.resolve("corpora/synthetic/documents");
    Map<String, String> generated = SyntheticCorpusGenerator.generate();
    try (var files = Files.list(dir)) {
      assertThat(files.map(f -> f.getFileName().toString()).toList())
          .containsExactlyInAnyOrderElementsOf(generated.keySet());
    }
    for (Map.Entry<String, String> e : generated.entrySet()) {
      assertThat(Files.readString(dir.resolve(e.getKey()))).as(e.getKey()).isEqualTo(e.getValue());
    }
  }

  /** Expected values follow from the generator's rules; see the derivation next to each assertion. */
  @Test
  void syntheticCorpusProfileShowsTheDeliberateAmbiguity() {
    ProfileReport report = profileCorpus(Fixtures.SYNTHETIC_CORPUS);
    assertThat(report.synthetic()).isTrue();
    assertThat(ProfileMarkdown.render(report)).startsWith("# Profile of corpus `synthetic` (SYNTHETIC)");
    CollectionProfile p = report.collection("incident");

    // 48 regular documents + 4 defective ones; 2 do not parse, 1 has the wrong root
    assertThat(p.documents()).isEqualTo(52);
    assertThat(p.documentsByFormat()).containsOnly(Map.entry("JSON", 26), Map.entry("XML", 26));
    assertThat(p.recordsProfiled()).isEqualTo(49);
    assertThat(p.notProfiled()).extracting(ProfileReport.Skipped::uri, ProfileReport.Skipped::reason).containsExactly(
        tuple("documents/incident-9001-malformed.xml", "PARSE_ERROR"),
        tuple("documents/incident-9002-truncated.json", "PARSE_ERROR"),
        tuple("documents/incident-9003-wrong-root.xml", "NO_RECORD_ROOT"));

    // JSON: 24 regular documents minus #17 without id, plus 9004 = 24. XML: 24 minus #30 = 23.
    assertThat(p.field("id").documentsPresent()).isEqualTo(24);
    assertThat(p.field("@id").documentsPresent()).isEqualTo(23);
    assertThat(p.field("id").ambiguity(Profiler.XML_VS_JSON).detail()).startsWith("path exists only in JSON");

    FieldProfile severity = p.field("severity");
    assertThat(severity.has(Profiler.TYPE_CONFLICT)).isTrue();          // "high" (#5), "low" (#12)
    assertThat(severity.has(Profiler.REPRESENTATION_CONFLICT)).isTrue(); // 3 and "3" in JSON
    assertThat(severity.has(Profiler.SCALAR_VS_ARRAY)).isTrue();         // 9004 carries [2, 4]
    assertThat(severity.classification()).isEqualTo(ProfileReport.SEMI_STRUCTURED);

    // slash dates are written by documents with i%8 == 4 (month first) and i%8 == 5 (day first), on day
    // 2024-01-01 + 3i: month-first 4,28,36 are unambiguous and 12,20,44 ambiguous; day-first 5,29,37,45
    // are unambiguous and 13,21 ambiguous
    FieldProfile reported = p.field("reportedDate");
    assertThat(reported.ambiguity(Profiler.DAY_MONTH_ORDER).detail())
        .isEqualTo("slash dates: 3 only valid month-first, 4 only valid day-first, 5 valid either way");
    assertThat(reported.has(Profiler.DATE_FORMAT_CONFLICT)).isTrue();
    assertThat(reported.formats()).containsEntry("slash", 12).containsEntry("yyyyMMdd", 6).containsEntry("d MMM yyyy", 6);
    assertThat(reported.ambiguity(Profiler.TYPE_CONFLICT).evidence())
        .anySatisfy(e -> assertThat(e.value()).isEqualTo("\"unknown\"")); // #22

    assertThat(p.field("reporter").ambiguity(Profiler.TYPE_CONFLICT).detail()).contains("string x24").contains("object x24");
    assertThat(p.field("tags").has(Profiler.SCALAR_VS_ARRAY)).isTrue();
    assertThat(p.field("status").has(Profiler.CASE_VARIANTS)).isTrue();
    assertThat(p.field("status").classification()).isEqualTo(ProfileReport.STRUCTURED);

    // mixed content: XML documents with i%4 == 0 (12 of them) except #24, whose narrative is the short form
    FieldProfile narrative = p.field("narrative");
    assertThat(narrative.classification()).isEqualTo(ProfileReport.UNSTRUCTURED);
    assertThat(narrative.types()).containsEntry("mixed", 11);
    assertThat(narrative.has(Profiler.MIXED_CONTENT)).isTrue();
    assertThat(narrative.documentsPresent()).isEqualTo(48); // all 49 records except #41
    assertThat(p.field("notes").classification()).isEqualTo(ProfileReport.UNSTRUCTURED);
  }

  @Test
  void proposedDecisionsAreConservative() {
    Decisions proposed = DecisionProposer.propose(profileCorpus(Fixtures.SYNTHETIC_CORPUS));
    Decisions.Entity incident = proposed.entity("incident");
    assertThat(incident.description()).startsWith("DRAFT");
    assertThat(incident.field("status").role()).isEqualTo(Decisions.COLUMN);
    assertThat(incident.field("closed_date").type()).isEqualTo(Decisions.DATE);
    assertThat(incident.field("narrative").role()).isEqualTo(Decisions.FULLTEXT);
    // anything with a WARN is parked for a person, never typed automatically
    assertThat(incident.field("severity").role()).isEqualTo(Decisions.JSONB);
    assertThat(incident.field("reported_date").role()).isEqualTo(Decisions.JSONB);
    assertThat(incident.field("reporter").role()).isEqualTo(Decisions.JSONB);
    proposed.validate();
  }

  @Test
  void repositoryCorpusProfile() throws Exception {
    ProfileReport report = profileCorpus(Fixtures.REPO_CORPUS);
    assertThat(report.synthetic()).isFalse();

    // examples/dhf-flow/data/Organizations holds 20 files per source directory
    CollectionProfile org = report.collection("organization");
    assertThat(org.documents()).isEqualTo(40);
    assertThat(org.recordsProfiled()).isEqualTo(40);
    assertThat(org.rootShapes()).extracting(ProfileReport.RootShape::root, ProfileReport.RootShape::documents)
        .containsExactlyInAnyOrder(tuple("/organization", 20),
            tuple("/org", 20));
    assertThat(org.field("orgName").presenceRate()).isEqualTo(0.5);
    assertThat(org.field("companyName").presenceRate()).isEqualTo(0.5);
    assertThat(org.field("orgName").has(Profiler.ROOT_SPECIFIC)).isTrue();
    assertThat(org.field("mission").classification()).isEqualTo(ProfileReport.UNSTRUCTURED);
    // every Source1 organization lists several offices, so a phone is one of many per record: regular in
    // format, but not a single typed value
    assertThat(org.field("offices/phone").cardinality()).isEqualTo("0..n");
    assertThat(org.field("offices/phone").classification()).isEqualTo(ProfileReport.SEMI_STRUCTURED);
    assertThat(org.field("offices/phone").formats()).hasSize(1);
    assertThat(org.field("primaryPhone").classification()).isEqualTo(ProfileReport.STRUCTURED);

    CollectionProfile person = report.collection("person");
    assertThat(person.recordsProfiled() + person.notProfiled().size()).isEqualTo(person.documents());
    assertThat(person.rootShapes()).extracting(ProfileReport.RootShape::root).contains("/envelope", "/MDM");
    // auditing/test-data/doc3.xml carries <LocationPostalCode>04101</LocationPostalCode>
    Path doc3 = CorpusReader.baseDir(Fixtures.REPO_CORPUS, CorpusReader.readConfig(Fixtures.REPO_CORPUS))
        .resolve("src/test/ml-modules/root/test/suites/auditing/test-data/doc3.xml");
    assertThat(Files.readString(doc3)).contains("<LocationPostalCode>04101</LocationPostalCode>");
    assertThat(person.field("Address/AddressType/LocationPostalCode").ambiguity(Profiler.TYPE_CONFLICT).evidence())
        .anySatisfy(e -> assertThat(e.value()).isEqualTo("\"04101\""));
    assertThat(person.field("PersonBirthDate").has(Profiler.DIGITS_OR_DATE)).isTrue();
    assertThat(person.field("CaseAmount").ambiguity(Profiler.XML_VS_JSON).severity()).isEqualTo(Profiler.INFO);
    assertThat(person.field("CaseAmount").classification()).isEqualTo(ProfileReport.STRUCTURED);
    // matching/test-data/doc4.xml and namespaced-doc4.xml carry two LocationState elements
    assertThat(person.field("Address/AddressType/LocationState").ambiguity(Profiler.MULTI_VALUED).detail())
        .startsWith("more than one value in 2 of the ");
  }
}
