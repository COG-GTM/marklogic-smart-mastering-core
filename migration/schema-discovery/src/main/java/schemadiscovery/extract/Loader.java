package schemadiscovery.extract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import schemadiscovery.decide.Decisions;
import schemadiscovery.profile.CorpusConfig;
import schemadiscovery.profile.CorpusReader;
import schemadiscovery.profile.SourceDoc;

/**
 * Loads a corpus: every document is stored byte for byte, then lands either in its entity table
 * (typed columns + JSONB) and the OpenSearch index, or in the rejects table with the reasons.
 */
public final class Loader {

  private static final ObjectMapper JSON = new ObjectMapper();

  public record EntitySummary(String entity, int documents, int loaded, int rejectedDocuments,
                              int rejectRows, Map<String, Integer> rejectsByReason, long indexed) {}

  public record Summary(String corpus, List<EntitySummary> entities) {}

  private Loader() {}

  public static Summary load(CorpusConfig config, Path base, Decisions decisions,
                             Connection connection, OpenSearchClient openSearch) throws SQLException {
    boolean autoCommit = connection.getAutoCommit();
    connection.setAutoCommit(false);
    try {
      try (Statement st = connection.createStatement()) {
        for (String ddl : Schema.ddl(decisions)) {
          st.execute(ddl);
        }
      }
      // re-runnable: a corpus is replaced as a whole (entity rows and rejects cascade)
      try (PreparedStatement ps = connection.prepareStatement("DELETE FROM sd_source_document WHERE corpus = ?")) {
        ps.setString(1, config.corpus());
        ps.executeUpdate();
      }
      List<Pending> pending = new ArrayList<>();
      for (Decisions.Entity entity : decisions.entities()) {
        CorpusConfig.Collection collection = config.collections().stream()
            .filter(c -> c.name().equals(entity.collection())).findFirst()
            .orElseThrow(() -> new IllegalArgumentException(
                "entity " + entity.entity() + " refers to unknown collection " + entity.collection()));
        pending.add(loadEntity(config.corpus(), entity, collection, CorpusReader.read(base, collection), connection));
      }
      connection.commit();
      // OpenSearch is not transactional: it is only touched once PostgreSQL has committed, and can
      // always be rebuilt from the fulltext column by loading again
      List<EntitySummary> summaries = new ArrayList<>();
      for (Pending p : pending) {
        openSearch.recreateIndex(p.entity().table(), indexDefinition(p.entity()));
        if (!p.bulk().isEmpty()) {
          openSearch.bulk(p.bulk());
        }
        summaries.add(new EntitySummary(p.entity().entity(), p.documents(), p.loaded(), p.rejectedDocuments(),
            p.rejectRows(), p.rejectsByReason(), openSearch.count(p.entity().table())));
      }
      return new Summary(config.corpus(), summaries);
    } catch (SQLException | RuntimeException e) {
      connection.rollback();
      throw e;
    } finally {
      connection.setAutoCommit(autoCommit);
    }
  }

  private record Pending(Decisions.Entity entity, int documents, int loaded, int rejectedDocuments, int rejectRows,
                         Map<String, Integer> rejectsByReason, String bulk) {}

  private static Pending loadEntity(String corpus, Decisions.Entity entity, CorpusConfig.Collection collection,
                                    List<SourceDoc> docs, Connection connection) throws SQLException {
    List<Decisions.Field> columns = entity.fieldsWithRole(Decisions.COLUMN);
    StringBuilder insert = new StringBuilder("INSERT INTO " + entity.table() + " (doc_id, source_format, record_root");
    columns.forEach(c -> insert.append(", ").append(c.name()));
    insert.append(", variable, fulltext) VALUES (?, ?, ?").append(", ?".repeat(columns.size()))
        .append(", ?::jsonb, ?::jsonb)");

    int loaded = 0;
    int rejectedDocs = 0;
    int rejectRows = 0;
    Map<String, Integer> byReason = new TreeMap<>();
    StringBuilder bulk = new StringBuilder();

    try (PreparedStatement source = connection.prepareStatement(
             "INSERT INTO sd_source_document (doc_id, doc_uri, corpus, entity, source_format, sha256, byte_length,"
                 + " content, outcome) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)");
         PreparedStatement reject = connection.prepareStatement(
             "INSERT INTO sd_reject (doc_id, entity, reason_code, field_name, source_path, offending_value, detail)"
                 + " VALUES (?, ?, ?, ?, ?, ?, ?)");
         PreparedStatement row = connection.prepareStatement(insert.toString())) {
      for (SourceDoc doc : docs) {
        Extractor.Result result = Extractor.extract(doc, entity, collection.recordRoots());
        String docId = docId(corpus, doc.uri());

        source.setString(1, docId);
        source.setString(2, doc.uri());
        source.setString(3, corpus);
        source.setString(4, entity.entity());
        source.setString(5, doc.format().name());
        source.setString(6, sha256(doc.bytes()));
        source.setInt(7, doc.bytes().length);
        source.setBytes(8, doc.bytes());
        source.setString(9, result.loaded() ? "LOADED" : "REJECTED");
        source.executeUpdate();

        if (!result.loaded()) {
          rejectedDocs++;
          for (Extractor.Reject r : result.rejects()) {
            rejectRows++;
            byReason.merge(r.reasonCode(), 1, Integer::sum);
            reject.setString(1, docId);
            reject.setString(2, entity.entity());
            reject.setString(3, r.reasonCode());
            reject.setString(4, r.field());
            reject.setString(5, r.sourcePath());
            reject.setString(6, r.offendingValue());
            reject.setString(7, r.detail());
            reject.executeUpdate();
          }
          continue;
        }

        loaded++;
        Extractor.Extracted rec = result.record();
        int i = 1;
        row.setString(i++, docId);
        row.setString(i++, doc.format().name());
        row.setString(i++, rec.recordRoot());
        for (Decisions.Field c : columns) {
          Object v = rec.columns().get(c.name());
          if (v == null) {
            row.setNull(i++, sqlType(c.type()));
          } else if (v instanceof Long l) {
            row.setLong(i++, l);
          } else if (v instanceof BigDecimal d) {
            row.setBigDecimal(i++, d);
          } else if (v instanceof LocalDate d) {
            row.setObject(i++, d);
          } else {
            row.setString(i++, (String) v);
          }
        }
        row.setString(i++, rec.variable().toString());
        row.setString(i, rec.fulltext().toString());
        row.executeUpdate();

        ObjectNode action = JSON.createObjectNode();
        action.putObject("index").put("_index", entity.table()).put("_id", docId);
        ObjectNode indexed = rec.fulltext().deepCopy();
        indexed.put("doc_id", docId);
        bulk.append(action).append('\n').append(indexed).append('\n');
      }
    }

    return new Pending(entity, docs.size(), loaded, rejectedDocs, rejectRows, byReason, bulk.toString());
  }

  /** Only the unstructured fields are indexed; structured filtering stays in PostgreSQL. */
  static ObjectNode indexDefinition(Decisions.Entity entity) {
    ObjectNode def = JSON.createObjectNode();
    def.putObject("settings").put("number_of_shards", 1).put("number_of_replicas", 0);
    ObjectNode props = def.putObject("mappings").put("dynamic", "strict").putObject("properties");
    props.putObject("doc_id").put("type", "keyword");
    for (Decisions.Field f : entity.fieldsWithRole(Decisions.FULLTEXT)) {
      props.putObject(f.name()).put("type", "text").put("analyzer", "english");
    }
    return def;
  }

  /** Stable, URL-safe identifier of a document: the first 16 hex digits of sha256("corpus:uri"). */
  public static String docId(String corpus, String uri) {
    return sha256((corpus + ":" + uri).getBytes(StandardCharsets.UTF_8)).substring(0, 16);
  }

  public static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static int sqlType(String type) {
    return switch (type) {
      case Decisions.INTEGER -> Types.BIGINT;
      case Decisions.DECIMAL -> Types.NUMERIC;
      case Decisions.DATE -> Types.DATE;
      default -> Types.VARCHAR;
    };
  }
}
