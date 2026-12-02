package schemadiscovery;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import schemadiscovery.decide.Decisions;
import schemadiscovery.extract.Loader;
import schemadiscovery.extract.OpenSearchClient;
import schemadiscovery.profile.CorpusConfig;
import schemadiscovery.profile.CorpusReader;
import schemadiscovery.profile.SourceDoc;

/** Extraction into real PostgreSQL and OpenSearch (Testcontainers). */
class ExtractionLoadTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Synthetic documents that must be rejected, derived from the generator's rules, not from a run:
   * 5 severity "high"; 12 severity "low" and an ambiguous slash date; 13, 20, 21, 44 ambiguous slash
   * dates; 17 and 30 no id; 22 date "unknown"; 9001 and 9002 do not parse; 9003 wrong root; 9004 two
   * severities.
   */
  static final Map<String, List<String>> EXPECTED_SYNTHETIC_REJECTS = new TreeMap<>(Map.ofEntries(
      Map.entry("documents/incident-0005.json", List.of("TYPE_MISMATCH")),
      Map.entry("documents/incident-0012.xml", List.of("TYPE_MISMATCH", "AMBIGUOUS_DATE")),
      Map.entry("documents/incident-0013.json", List.of("AMBIGUOUS_DATE")),
      Map.entry("documents/incident-0017.json", List.of("MISSING_REQUIRED")),
      Map.entry("documents/incident-0020.xml", List.of("AMBIGUOUS_DATE")),
      Map.entry("documents/incident-0021.json", List.of("AMBIGUOUS_DATE")),
      Map.entry("documents/incident-0022.xml", List.of("TYPE_MISMATCH")),
      Map.entry("documents/incident-0030.xml", List.of("MISSING_REQUIRED")),
      Map.entry("documents/incident-0044.xml", List.of("AMBIGUOUS_DATE")),
      Map.entry("documents/incident-9001-malformed.xml", List.of("PARSE_ERROR")),
      Map.entry("documents/incident-9002-truncated.json", List.of("PARSE_ERROR")),
      Map.entry("documents/incident-9003-wrong-root.xml", List.of("NO_RECORD_ROOT")),
      Map.entry("documents/incident-9004-severity-list.json", List.of("CARDINALITY"))));

  private static List<SourceDoc> docs(String corpus, String collection) {
    Path corpusFile = LoadedStack.CORPORA.get(corpus);
    CorpusConfig config = CorpusReader.readConfig(corpusFile);
    return CorpusReader.read(CorpusReader.baseDir(corpusFile, config),
        config.collections().stream().filter(c -> c.name().equals(collection)).findFirst().orElseThrow());
  }

  private static long count(Connection c, String sql) throws Exception {
    try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getLong(1);
    }
  }

  @Test
  void everyDocumentIsPreservedByteForByteWhetherLoadedOrRejected() throws Exception {
    try (Connection c = LoadedStack.connection()) {
      int checked = 0;
      for (String[] cc : new String[][] {{"repo", "person"}, {"repo", "organization"}, {"synthetic", "incident"}}) {
        for (SourceDoc doc : docs(cc[0], cc[1])) {
          try (var ps = c.prepareStatement(
              "SELECT content, sha256, byte_length FROM sd_source_document WHERE corpus = ? AND doc_uri = ?")) {
            ps.setString(1, cc[0]);
            ps.setString(2, doc.uri());
            try (ResultSet rs = ps.executeQuery()) {
              assertThat(rs.next()).as("stored: " + doc.uri()).isTrue();
              assertThat(rs.getBytes("content")).as(doc.uri()).isEqualTo(doc.bytes());
              assertThat(rs.getString("sha256")).isEqualTo(Loader.sha256(doc.bytes()));
              assertThat(rs.getInt("byte_length")).isEqualTo(doc.bytes().length);
            }
          }
          checked++;
        }
      }
      assertThat(count(c, "SELECT COUNT(*) FROM sd_source_document")).isEqualTo(checked);
    }
  }

  @Test
  void everyDocumentEndsUpInExactlyOnePlace() throws Exception {
    try (Connection c = LoadedStack.connection()) {
      for (String[] cc : new String[][] {{"repo", "person"}, {"repo", "organization"}, {"synthetic", "incident"}}) {
        String entity = cc[1];
        long documents = count(c, "SELECT COUNT(*) FROM sd_source_document WHERE entity = '" + entity + "'");
        long rows = count(c, "SELECT COUNT(*) FROM sd_" + entity);
        long rejectedDocs = count(c, "SELECT COUNT(DISTINCT doc_id) FROM sd_reject WHERE entity = '" + entity + "'");
        long both = count(c, "SELECT COUNT(*) FROM sd_" + entity + " t JOIN sd_reject r USING (doc_id)");
        assertThat(documents).as(entity).isEqualTo(docs(cc[0], cc[1]).size());
        assertThat(rows + rejectedDocs).as(entity + ": loaded + rejected = read").isEqualTo(documents);
        assertThat(both).as(entity + ": never both").isZero();
        assertThat(count(c, "SELECT COUNT(*) FROM sd_source_document s WHERE entity = '" + entity
            + "' AND (outcome = 'LOADED') <> EXISTS (SELECT 1 FROM sd_" + entity + " t WHERE t.doc_id = s.doc_id)")).isZero();
        Loader.EntitySummary summary = LoadedStack.summary(cc[0], entity);
        assertThat(summary.documents()).isEqualTo((int) documents);
        assertThat(summary.loaded()).isEqualTo((int) rows);
        assertThat(summary.rejectedDocuments()).isEqualTo((int) rejectedDocs);
      }
    }
  }

  @Test
  void syntheticRejectsAreExactlyTheDocumentsThatDoNotFitEachWithItsReason() throws Exception {
    Map<String, List<String>> actual = new TreeMap<>();
    try (Connection c = LoadedStack.connection(); Statement st = c.createStatement();
         ResultSet rs = st.executeQuery("SELECT s.doc_uri, r.reason_code, r.detail FROM sd_reject r"
             + " JOIN sd_source_document s USING (doc_id) WHERE r.entity = 'incident' ORDER BY r.reject_id")) {
      while (rs.next()) {
        actual.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
        assertThat(rs.getString(3)).isNotBlank();
      }
    }
    assertThat(actual).isEqualTo(EXPECTED_SYNTHETIC_REJECTS);
    // 52 documents - 13 rejected
    assertThat(LoadedStack.summary("synthetic", "incident").loaded()).isEqualTo(39);
    assertThat(LoadedStack.summary("synthetic", "incident").rejectRows()).isEqualTo(14);
  }

  @Test
  void rejectRowsCarryFieldPathAndOffendingValue() throws Exception {
    try (Connection c = LoadedStack.connection(); Statement st = c.createStatement();
         ResultSet rs = st.executeQuery("SELECT r.* FROM sd_reject r JOIN sd_source_document s USING (doc_id)"
             + " WHERE s.doc_uri = 'documents/incident-0012.xml' ORDER BY r.reject_id")) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getString("field_name")).isEqualTo("severity");
      assertThat(rs.getString("source_path")).isEqualTo("severity");
      assertThat(rs.getString("offending_value")).isEqualTo("low");
      assertThat(rs.next()).isTrue();
      assertThat(rs.getString("reason_code")).isEqualTo("AMBIGUOUS_DATE");
      assertThat(rs.getString("offending_value")).isEqualTo("02/06/2024");
      assertThat(rs.next()).isFalse();
    }
  }

  @Test
  void structuredFieldsAreTypedColumnsAndVariablePartsAreJsonb() throws Exception {
    Map<String, String> types = new TreeMap<>();
    try (Connection c = LoadedStack.connection(); Statement st = c.createStatement();
         ResultSet rs = st.executeQuery("SELECT column_name, data_type FROM information_schema.columns"
             + " WHERE table_name = 'sd_incident'")) {
      while (rs.next()) {
        types.put(rs.getString(1), rs.getString(2));
      }
    }
    assertThat(types).containsEntry("incident_id", "text").containsEntry("severity", "bigint")
        .containsEntry("reported_date", "date").containsEntry("closed_date", "date")
        .containsEntry("variable", "jsonb").containsEntry("fulltext", "jsonb");

    try (Connection c = LoadedStack.connection(); Statement st = c.createStatement()) {
      // #4 (XML): 01/13/2024, severity 1 + 4 % 5 = 5 written as text, site as a bare code (4 % 3 == 1)
      try (ResultSet rs = st.executeQuery("SELECT severity, reported_date, status, source_format,"
          + " variable->>'site' AS site_code, jsonb_typeof(variable->'tags') AS tags_type,"
          + " variable->'_unmapped'->'details'->'asset'->>'serial' AS serial"
          + " FROM sd_incident WHERE incident_id = 'INC-0004'")) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getLong("severity")).isEqualTo(5L);
        assertThat(rs.getDate("reported_date").toLocalDate()).hasToString("2024-01-13");
        assertThat(rs.getString("source_format")).isEqualTo("XML");
        assertThat(rs.getString("site_code")).isEqualTo("S-02");
        assertThat(rs.getString("serial")).isEqualTo("SN-1004");
      }
      // #6 (XML): site with the code in an attribute and the name as text (6 % 3 == 0)
      try (ResultSet rs = st.executeQuery("SELECT variable->'site'->>'@code' AS code, variable->'site'->>'#text' AS name"
          + " FROM sd_incident WHERE incident_id = 'INC-0006'")) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString("code")).isEqualTo("S-01");
        assertThat(rs.getString("name")).isEqualTo("North Plant");
      }
      // typed columns can be queried as types: every loaded severity is 1..5 and dates sort as dates
      assertThat(count(c, "SELECT COUNT(*) FROM sd_incident WHERE severity NOT BETWEEN 1 AND 5")).isZero();
      assertThat(count(c, "SELECT COUNT(*) FROM sd_incident WHERE reported_date < DATE '2024-01-01'"
          + " OR reported_date > DATE '2024-06-30'")).isZero();
      // reporter stays as found: both shapes are in the JSONB column
      assertThat(count(c, "SELECT COUNT(*) FROM sd_incident WHERE jsonb_typeof(variable->'reporter') = 'string'")).isPositive();
      assertThat(count(c, "SELECT COUNT(*) FROM sd_incident WHERE jsonb_typeof(variable->'reporter') = 'object'")).isPositive();
      // leading zero survives because the decision was text (repository corpus, auditing/test-data/doc3.xml)
      assertThat(count(c, "SELECT COUNT(*) FROM sd_person WHERE postal_code = '04101'")).isPositive();
      assertThat(count(c, "SELECT COUNT(*) FROM sd_person WHERE birth_date = DATE '1980-10-01'")).isPositive();
      // two source vocabularies land in one column
      assertThat(count(c, "SELECT COUNT(*) FROM sd_organization WHERE name IS NOT NULL")).isEqualTo(40);
    }
  }

  @Test
  void unstructuredTextIsSearchableInOpenSearch() throws Exception {
    OpenSearchClient os = LoadedStack.openSearch();
    assertThat(os.count("sd_incident")).isEqualTo(LoadedStack.summary("synthetic", "incident").loaded());
    assertThat(os.count("sd_organization")).isEqualTo(40);

    // "leaking" is written for pair index k = i / 2 with k % 4 == 0, i.e. documents 1, 8, 9, 16, 17, 24, 25,
    // 32, 33, 40, 41, 48. 17 is rejected, 24 has the short narrative, 41 has none: nine remain.
    JsonNode hits = os.search("sd_incident", JSON.readTree(
        "{\"size\":100,\"query\":{\"match\":{\"narrative\":\"leaking\"}}}")).path("hits").path("hits");
    Set<String> ids = new TreeSet<>();
    hits.forEach(h -> ids.add(h.path("_id").asText()));
    Set<String> expected = new TreeSet<>();
    for (int i : new int[] {1, 8, 9, 16, 25, 32, 33, 40, 48}) {
      expected.add(Loader.docId("synthetic", String.format("documents/incident-%04d.%s", i, i % 2 == 1 ? "json" : "xml")));
    }
    assertThat(ids).isEqualTo(expected);

    // the analyzer stems: "leak" finds the same documents; inline XML markup did not hide the words
    JsonNode stemmed = os.search("sd_incident", JSON.readTree(
        "{\"size\":100,\"query\":{\"match\":{\"narrative\":\"leak\"}}}")).path("hits").path("total").path("value");
    assertThat(stemmed.asInt()).isEqualTo(9);
    // notes are indexed as a separate field
    assertThat(os.search("sd_incident", JSON.readTree("{\"query\":{\"match\":{\"notes\":\"supervisor\"}}}"))
        .path("hits").path("total").path("value").asInt()).isPositive();
  }

  @Test
  void loadIsRepeatableWithoutDuplicates() throws Exception {
    try (Connection c = LoadedStack.connection()) {
      long before = count(c, "SELECT COUNT(*) FROM sd_source_document");
      long rejectsBefore = count(c, "SELECT COUNT(*) FROM sd_reject");
      Path corpusFile = Fixtures.SYNTHETIC_CORPUS;
      CorpusConfig config = CorpusReader.readConfig(corpusFile);
      Loader.Summary again = Loader.load(config, CorpusReader.baseDir(corpusFile, config),
          Decisions.read(Fixtures.SYNTHETIC_DECISIONS), c, LoadedStack.openSearch());
      assertThat(again).isEqualTo(LoadedStack.SUMMARIES.get("synthetic"));
      assertThat(count(c, "SELECT COUNT(*) FROM sd_source_document")).isEqualTo(before);
      assertThat(count(c, "SELECT COUNT(*) FROM sd_reject")).isEqualTo(rejectsBefore);
    }
  }

  @Test
  void loadSummaryIsWrittenForTheReadme() throws Exception {
    assertThat(Files.exists(LoadedStack.OUT.resolve("synthetic/load-summary.json"))).isTrue();
    assertThat(Files.exists(LoadedStack.OUT.resolve("repo/load-summary.json"))).isTrue();
  }
}
