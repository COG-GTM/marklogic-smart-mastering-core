package schemadiscovery.extract;

import java.util.ArrayList;
import java.util.List;
import schemadiscovery.decide.Decisions;

/** PostgreSQL DDL generated from the decisions. */
public final class Schema {

  public static final String SOURCE_TABLE = "sd_source_document";
  public static final String REJECT_TABLE = "sd_reject";

  private Schema() {}

  public static List<String> ddl(Decisions decisions) {
    List<String> out = new ArrayList<>();
    out.add("""
        CREATE TABLE IF NOT EXISTS sd_source_document (
          doc_id        TEXT PRIMARY KEY,
          doc_uri       TEXT NOT NULL,
          corpus        TEXT NOT NULL,
          entity        TEXT NOT NULL,
          source_format TEXT NOT NULL CHECK (source_format IN ('XML', 'JSON')),
          sha256        TEXT NOT NULL,
          byte_length   INTEGER NOT NULL,
          content       BYTEA NOT NULL,
          outcome       TEXT NOT NULL CHECK (outcome IN ('LOADED', 'REJECTED')),
          UNIQUE (corpus, doc_uri)
        )""");
    out.add("""
        CREATE TABLE IF NOT EXISTS sd_reject (
          reject_id       BIGSERIAL PRIMARY KEY,
          doc_id          TEXT NOT NULL REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
          entity          TEXT NOT NULL,
          reason_code     TEXT NOT NULL,
          field_name      TEXT,
          source_path     TEXT,
          offending_value TEXT,
          detail          TEXT NOT NULL
        )""");
    for (Decisions.Entity e : decisions.entities()) {
      StringBuilder sb = new StringBuilder("CREATE TABLE IF NOT EXISTS " + e.table() + " (\n"
          + "  doc_id        TEXT PRIMARY KEY REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,\n"
          + "  source_format TEXT NOT NULL,\n"
          + "  record_root   TEXT NOT NULL,\n");
      for (Decisions.Field f : e.fieldsWithRole(Decisions.COLUMN)) {
        sb.append("  ").append(f.name()).append(' ').append(sqlType(f.type()))
            .append(f.isRequired() ? " NOT NULL" : "").append(",\n");
      }
      sb.append("  variable      JSONB NOT NULL,\n  fulltext      JSONB NOT NULL\n)");
      out.add(sb.toString());
    }
    return out;
  }

  public static String sqlType(String type) {
    return switch (type) {
      case Decisions.INTEGER -> "BIGINT";
      case Decisions.DECIMAL -> "NUMERIC";
      case Decisions.DATE -> "DATE";
      default -> "TEXT";
    };
  }
}
