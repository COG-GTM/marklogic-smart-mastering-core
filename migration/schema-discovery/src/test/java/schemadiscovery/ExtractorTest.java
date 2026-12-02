package schemadiscovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static schemadiscovery.Fixtures.json;
import static schemadiscovery.Fixtures.xml;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Extractor;
import schemadiscovery.extract.Extractor.Reject;
import schemadiscovery.extract.Extractor.Result;
import schemadiscovery.extract.Schema;
import schemadiscovery.model.SourceFormat;
import schemadiscovery.profile.SourceDoc;

class ExtractorTest {

  private static final List<String> ROOTS = List.of("/r");

  private static Decisions.Field column(String name, String type, boolean required, String... paths) {
    return new Decisions.Field(name, List.of(paths), Decisions.COLUMN, type, required ? Boolean.TRUE : null,
        type.equals(Decisions.DATE) ? List.of("yyyy-MM-dd", "yyyyMMdd", "d MMM yyyy", Decisions.SLASH_UNAMBIGUOUS) : null, null);
  }

  private static Decisions.Entity entity(Decisions.Field... fields) {
    return new Decisions.Entity("t", "t", null, List.of(fields));
  }

  private static final Decisions.Entity ENTITY = entity(
      column("ref", Decisions.TEXT, true, "id", "@id"),
      column("n", Decisions.INTEGER, false, "n"),
      column("amount", Decisions.DECIMAL, false, "amount"),
      column("day", Decisions.DATE, false, "day"),
      new Decisions.Field("who", List.of("who"), Decisions.JSONB, null, null, null, null),
      new Decisions.Field("story", List.of("story", "note"), Decisions.FULLTEXT, null, null, null, null));

  private static Result run(SourceDoc doc) {
    return Extractor.extract(doc, ENTITY, ROOTS);
  }

  @Test
  void typedColumnsJsonbFullTextAndUnmappedFromJson() {
    Result r = run(json("1.json", """
        {"r":{"id":"A-1","n":7,"amount":12.50,"day":"2024-03-05","who":{"given":"Avery","family":"Example"},
              "story":"The valve was replaced.","extra":{"k":[1,"two"]},"flag":true}}"""));
    assertThat(r.loaded()).isTrue();
    assertThat(r.record().recordRoot()).isEqualTo("/r");
    assertThat(r.record().columns()).containsEntry("ref", "A-1").containsEntry("n", 7L)
        .containsEntry("amount", new BigDecimal("12.50")).containsEntry("day", LocalDate.of(2024, 3, 5));
    assertThat(r.record().variable().toString())
        .isEqualTo("{\"who\":{\"given\":\"Avery\",\"family\":\"Example\"},\"_unmapped\":{\"extra\":{\"k\":[1,\"two\"]},\"flag\":true}}");
    assertThat(r.record().fulltext().toString()).isEqualTo("{\"story\":[\"The valve was replaced.\"]}");
  }

  @Test
  void sameRecordFromXmlGivesTheSameTypedValues() {
    Result r = run(xml("1.xml", """
        <r id="A-1"><n>7</n><amount>12.50</amount><day>20240305</day>
          <who><given>Avery</given><family>Example</family></who>
          <note>The <part>valve</part> was replaced.</note><note by="x">Second note.</note>
          <extra><k>1</k><k>two</k></extra></r>"""));
    assertThat(r.loaded()).isTrue();
    assertThat(r.record().columns()).containsEntry("ref", "A-1").containsEntry("n", 7L)
        .containsEntry("amount", new BigDecimal("12.50")).containsEntry("day", LocalDate.of(2024, 3, 5));
    // XML has no types: leaves under JSONB stay strings, repeated elements become arrays
    assertThat(r.record().variable().toString())
        .isEqualTo("{\"who\":{\"given\":\"Avery\",\"family\":\"Example\"},\"_unmapped\":{\"extra\":{\"k\":[\"1\",\"two\"]}}}");
    // mixed content is flattened to text; a note with an attribute contributes its text
    assertThat(r.record().fulltext().toString())
        .isEqualTo("{\"story\":[\"The valve was replaced.\",\"Second note.\"]}");
  }

  @Test
  void optionalFieldsBecomeNullNotDefaults() {
    Result r = run(json("1.json", "{\"r\":{\"id\":\"A-1\",\"n\":null,\"amount\":\"\"}}"));
    assertThat(r.loaded()).isTrue();
    assertThat(r.record().columns()).containsEntry("n", null).containsEntry("amount", null).containsEntry("day", null);
    assertThat(r.record().variable().isEmpty()).isTrue();
    assertThat(r.record().fulltext().isEmpty()).isTrue();
  }

  @Test
  void digitsInAStringAreAcceptedOnlyWhenLossless() {
    assertThat(run(json("1.json", "{\"r\":{\"id\":\"A\",\"n\":\"42\"}}")).record().columns()).containsEntry("n", 42L);
    assertReject(run(json("2.json", "{\"r\":{\"id\":\"A\",\"n\":\"007\"}}")), Extractor.TYPE_MISMATCH, "n", "007");
    assertReject(run(json("3.json", "{\"r\":{\"id\":\"A\",\"n\":3.5}}")), Extractor.TYPE_MISMATCH, "n", "3.5");
    assertReject(run(json("4.json", "{\"r\":{\"id\":\"A\",\"n\":\"high\"}}")), Extractor.TYPE_MISMATCH, "n", "high");
    assertReject(run(json("5.json", "{\"r\":{\"id\":\"A\",\"n\":true}}")), Extractor.TYPE_MISMATCH, "n", "true");
    assertReject(run(json("6.json", "{\"r\":{\"id\":\"A\",\"amount\":\"1,200.50\"}}")), Extractor.TYPE_MISMATCH, "amount", "1,200.50");
    assertReject(run(json("7.json", "{\"r\":{\"id\":\"A\",\"n\":99999999999999999999}}")), Extractor.TYPE_MISMATCH, "n", "99999999999999999999");
  }

  @Test
  void datesAreParsedStrictlyAndAmbiguousOnesRejected() {
    assertThat(run(json("1.json", "{\"r\":{\"id\":\"A\",\"day\":\"5 Mar 2024\"}}")).record().columns())
        .containsEntry("day", LocalDate.of(2024, 3, 5));
    assertThat(run(json("2.json", "{\"r\":{\"id\":\"A\",\"day\":\"03/25/2024\"}}")).record().columns())
        .containsEntry("day", LocalDate.of(2024, 3, 25));
    assertThat(run(json("3.json", "{\"r\":{\"id\":\"A\",\"day\":\"25/03/2024\"}}")).record().columns())
        .containsEntry("day", LocalDate.of(2024, 3, 25));
    assertReject(run(json("4.json", "{\"r\":{\"id\":\"A\",\"day\":\"03/05/2024\"}}")), Extractor.AMBIGUOUS_DATE, "day", "03/05/2024");
    assertReject(run(json("5.json", "{\"r\":{\"id\":\"A\",\"day\":\"2024-02-30\"}}")), Extractor.TYPE_MISMATCH, "day", "2024-02-30");
    assertReject(run(json("6.json", "{\"r\":{\"id\":\"A\",\"day\":\"last Tuesday\"}}")), Extractor.TYPE_MISMATCH, "day", "last Tuesday");
    assertReject(run(json("7.json", "{\"r\":{\"id\":\"A\",\"day\":20240305}}")), Extractor.TYPE_MISMATCH, "day", "20240305");

    Decisions.Entity isoOnly = entity(new Decisions.Field("day", List.of("day"), Decisions.COLUMN, Decisions.DATE,
        null, List.of("yyyy-MM-dd"), null));
    assertReject(Extractor.extract(json("8.json", "{\"r\":{\"day\":\"20240305\"}}"), isoOnly, ROOTS),
        Extractor.UNSUPPORTED_DATE_FORMAT, "day", "20240305");
  }

  @Test
  void structuralMisfitsAreRejectedWithTheReason() {
    assertReject(run(json("1.json", "{\"r\":{\"n\":1}}")), Extractor.MISSING_REQUIRED, "ref", null);
    assertReject(run(json("2.json", "{\"r\":{\"id\":null}}")), Extractor.MISSING_REQUIRED, "ref", null);
    assertReject(run(json("3.json", "{\"r\":{\"id\":\"A\",\"n\":[1,2]}}")), Extractor.CARDINALITY, "n", "2 values");
    assertReject(run(xml("4.xml", "<r id=\"A\"><n>1</n><n>2</n></r>")), Extractor.CARDINALITY, "n", "2 values");
    assertReject(run(json("5.json", "{\"r\":{\"id\":\"A\",\"n\":{\"v\":1}}}")), Extractor.SHAPE_MISMATCH, "n", "{v}");
    assertReject(run(json("6.json", "{\"r\":{\"id\":\"A\",\"story\":{\"v\":1}}}")), Extractor.SHAPE_MISMATCH, "story", "{v}");
    assertReject(run(json("6b.json", "{\"r\":{\"id\":\"A\",\"story\":{\"#text\":null}}}")), Extractor.SHAPE_MISMATCH, "story", "{#text}");
    assertReject(run(xml("7.xml", "<r id=\"A\"><id>B</id></r>")), Extractor.AMBIGUOUS_SOURCE, "ref", null);
    assertThat(run(json("8.json", "{\"r\":{\"id\":\"A\",\"n\":[5]}}")).record().columns()).containsEntry("n", 5L);
  }

  @Test
  void documentLevelMisfits() {
    Result parse = run(json("1.json", "{\"r\":{\"id\":"));
    assertThat(parse.rejects()).singleElement().satisfies(r -> {
      assertThat(r.reasonCode()).isEqualTo(Extractor.PARSE_ERROR);
      assertThat(r.detail()).startsWith("JSON:");
    });
    assertThat(run(xml("2.xml", "<r><a></r>")).rejects()).extracting(Reject::reasonCode).containsExactly(Extractor.PARSE_ERROR);
    assertThat(run(xml("3.xml", "<memo><id>A</id></memo>")).rejects()).singleElement().satisfies(r -> {
      assertThat(r.reasonCode()).isEqualTo("NO_RECORD_ROOT");
      assertThat(r.detail()).contains("document starts with /memo");
    });
    assertThat(run(json("4.json", "{\"r\":[{\"id\":\"A\"},{\"id\":\"B\"}]}")).rejects())
        .extracting(Reject::reasonCode).containsExactly("NO_RECORD_ROOT");
    // DOCTYPE is refused outright (no entity expansion)
    assertThat(run(xml("5.xml", "<!DOCTYPE r [<!ENTITY e \"x\">]><r id=\"A\">&e;</r>")).rejects())
        .extracting(Reject::reasonCode).containsExactly(Extractor.PARSE_ERROR);
  }

  @Test
  void nulCharacterIsRejectedInsteadOfFailingTheWholeLoad() {
    Result r = run(json("1.json", "{\"r\":{\"id\":\"A\",\"story\":\"bad \\u0000 char\"}}"));
    assertThat(r.rejects()).extracting(Reject::reasonCode).containsExactly(Extractor.UNSUPPORTED_CHARACTER);
  }

  @Test
  void fieldsInsideNestedArraysAreResolved() {
    Decisions.Entity e = entity(new Decisions.Field("vals", List.of("grid/v"), Decisions.JSONB, null, null, null, null));
    Result r = Extractor.extract(json("1.json", "{\"r\":{\"grid\":[[{\"v\":1}],[{\"v\":2}]]}}"), e, ROOTS);
    assertThat(r.record().variable().get("vals").toString()).isEqualTo("[1,2]");
  }

  /** Newer JDKs refuse deep XML in the parser itself; switched off so that our own limit is what is tested. */
  private static void withoutJdkDepthLimit(org.junit.jupiter.api.function.Executable body) throws Throwable {
    String key = "jdk.xml.maxElementDepth";
    String before = System.getProperty(key);
    System.setProperty(key, "0");
    try {
      body.execute();
    } finally {
      if (before == null) {
        System.clearProperty(key);
      } else {
        System.setProperty(key, before);
      }
    }
  }

  @Test
  void veryDeepXmlIsRejectedInsteadOfExhaustingTheStack() throws Throwable {
    int depth = 100_000;
    String nested = "<a>".repeat(depth) + "</a>".repeat(depth);
    withoutJdkDepthLimit(() -> {
      for (String doc : List.of("<r>" + nested + "</r>", "<r>mixed content" + nested + "</r>")) {
        Result r = run(xml("deep.xml", doc));
        assertThat(r.rejects()).extracting(Reject::reasonCode).containsExactly("PARSE_ERROR");
        assertThat(r.rejects().get(0).detail()).contains("nested deeper than");
      }
    });
  }

  @Test
  void xmlAtTheDepthLimitIsStillRead() throws Throwable {
    int inner = schemadiscovery.model.DocParser.MAX_XML_DEPTH - 1;
    schemadiscovery.model.SourceFormat xml = schemadiscovery.model.SourceFormat.XML;
    java.util.function.Function<String, byte[]> root = inside ->
        ("<r>" + "<a>".repeat(inner - 1) + inside + "</a>".repeat(inner - 1) + "</r>")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    withoutJdkDepthLimit(() -> {
      // <r> is level 1, so the innermost <a> is at the limit and anything inside it is one too deep
      for (String allowed : List.of("<a/>", "<a>x</a>")) {
        schemadiscovery.model.DocParser.parse(root.apply(allowed), xml);
      }
      for (String tooDeep : List.of("<a><b/></a>", "<a>x<b>y</b></a>", "<a><b>y</b></a>")) {
        org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> schemadiscovery.model.DocParser.parse(root.apply(tooDeep), xml))
            .hasMessageContaining("nested deeper than");
      }
    });
  }

  @Test
  void requiredIsRefusedOnFieldsThatAreNotColumns() {
    Decisions d = new Decisions("c", List.of(entity(
        new Decisions.Field("extra", List.of("extra"), Decisions.JSONB, null, true, null, null))));
    org.assertj.core.api.Assertions.assertThatThrownBy(d::validate).hasMessageContaining("only a column can be required");
  }

  @Test
  void reservedFieldNamesAreRefused() {
    Decisions d = new Decisions("c", List.of(entity(column("doc_id", Decisions.TEXT, false, "id"))));
    org.assertj.core.api.Assertions.assertThatThrownBy(d::validate).hasMessageContaining("doc_id");
  }

  @Test
  void everyReasonIsReportedNotJustTheFirst() {
    Result r = run(json("1.json", "{\"r\":{\"n\":\"high\",\"day\":\"03/05/2024\"}}"));
    assertThat(r.loaded()).isFalse();
    assertThat(r.rejects()).extracting(Reject::reasonCode, Reject::field).containsExactly(
        tuple(Extractor.MISSING_REQUIRED, "ref"), tuple(Extractor.TYPE_MISMATCH, "n"), tuple(Extractor.AMBIGUOUS_DATE, "day"));
  }

  @Test
  void fieldsOutsideTheRecordRootUseAbsolutePaths() {
    Decisions.Entity e = entity(
        column("ref", Decisions.TEXT, true, "id"),
        new Decisions.Field("src", List.of("/env/head/source"), Decisions.JSONB, null, null, null, null));
    Result r = Extractor.extract(json("1.json", "{\"env\":{\"head\":{\"source\":\"S1\"},\"rec\":{\"id\":\"A\"}}}"), e, List.of("/env/rec"));
    assertThat(r.record().variable().toString()).isEqualTo("{\"src\":\"S1\"}");
  }

  // ---- synthetic corpus documents, by number (see SyntheticCorpusGenerator for the rules) ----------

  private static Result synthetic(String fileName) throws Exception {
    byte[] bytes = Files.readAllBytes(Fixtures.MODULE.resolve("corpora/synthetic/documents").resolve(fileName));
    Decisions.Entity incident = Decisions.read(Fixtures.SYNTHETIC_DECISIONS).entity("incident");
    return Extractor.extract(new SourceDoc("documents/" + fileName, "incident", SourceFormat.ofFileName(fileName), bytes),
        incident, List.of("/incident"));
  }

  @Test
  void syntheticDocumentsThatFit() throws Exception {
    // #2: XML, id in an attribute, date 2024-01-01 + 6 days written as yyyyMMdd, severity 1 + 2 % 5 as text
    Result two = synthetic("incident-0002.xml");
    assertThat(two.record().columns()).containsEntry("incident_id", "INC-0002")
        .containsEntry("reported_date", LocalDate.of(2024, 1, 7)).containsEntry("severity", 3L);
    // #4: 01/13/2024 can only be month-first; XML narrative with inline markup is flattened
    Result four = synthetic("incident-0004.xml");
    assertThat(four.record().columns()).containsEntry("reported_date", LocalDate.of(2024, 1, 13));
    assertThat(four.record().fulltext().get("narrative").get(0).asText())
        .startsWith("During the morning round the operator noticed that conveyor B was vibrating.");
    assertThat(four.record().variable().get("_unmapped").has("details")).isTrue();
    // #29: 28/03/2024 can only be day-first
    assertThat(synthetic("incident-0029.json").record().columns()).containsEntry("reported_date", LocalDate.of(2024, 3, 28));
    // #7: no reportedDate at all, severity "3" as a JSON string
    Result seven = synthetic("incident-0007.json");
    assertThat(seven.record().columns()).containsEntry("reported_date", null).containsEntry("severity", 3L);
    // status is not case-folded
    assertThat(synthetic("incident-0008.xml").record().columns()).containsEntry("status", "CLOSED");
  }

  @Test
  void syntheticDocumentsThatDoNotFit() throws Exception {
    assertReject(synthetic("incident-0005.json"), Extractor.TYPE_MISMATCH, "severity", "high");
    assertThat(synthetic("incident-0012.xml").rejects()).extracting(Reject::reasonCode, Reject::field, Reject::offendingValue)
        .containsExactly(tuple(Extractor.TYPE_MISMATCH, "severity", "low"), tuple(Extractor.AMBIGUOUS_DATE, "reported_date", "02/06/2024"));
    assertReject(synthetic("incident-0013.json"), Extractor.AMBIGUOUS_DATE, "reported_date", "09/02/2024");
    assertReject(synthetic("incident-0017.json"), Extractor.MISSING_REQUIRED, "incident_id", null);
    assertReject(synthetic("incident-0022.xml"), Extractor.TYPE_MISMATCH, "reported_date", "unknown");
    assertReject(synthetic("incident-0030.xml"), Extractor.MISSING_REQUIRED, "incident_id", null);
    assertReject(synthetic("incident-9004-severity-list.json"), Extractor.CARDINALITY, "severity", "2 values");
    assertThat(synthetic("incident-9001-malformed.xml").rejects()).extracting(Reject::reasonCode).containsExactly(Extractor.PARSE_ERROR);
    assertThat(synthetic("incident-9002-truncated.json").rejects()).extracting(Reject::reasonCode).containsExactly(Extractor.PARSE_ERROR);
    assertThat(synthetic("incident-9003-wrong-root.xml").rejects()).extracting(Reject::reasonCode).containsExactly("NO_RECORD_ROOT");
  }

  @Test
  void ddlHasTypedColumnsJsonbAndPreservedOriginal() {
    List<String> ddl = Schema.ddl(Decisions.read(Fixtures.SYNTHETIC_DECISIONS));
    assertThat(ddl.get(0)).contains("content       BYTEA NOT NULL");
    assertThat(ddl.get(1)).contains("reason_code     TEXT NOT NULL");
    assertThat(ddl.get(2)).contains("CREATE TABLE IF NOT EXISTS sd_incident")
        .contains("incident_id TEXT NOT NULL").contains("severity BIGINT,").contains("reported_date DATE,")
        .contains("variable      JSONB NOT NULL").contains("fulltext      JSONB NOT NULL");
  }

  private static void assertReject(Result result, String code, String field, String offendingValue) {
    assertThat(result.loaded()).as(result.doc().uri()).isFalse();
    assertThat(result.rejects()).as(result.doc().uri()).singleElement().satisfies(r -> {
      assertThat(r.reasonCode()).isEqualTo(code);
      assertThat(r.field()).isEqualTo(field);
      assertThat(r.offendingValue()).isEqualTo(offendingValue);
      assertThat(r.detail()).isNotBlank();
    });
  }
}
