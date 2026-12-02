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
);

CREATE TABLE IF NOT EXISTS sd_reject (
  reject_id       BIGSERIAL PRIMARY KEY,
  doc_id          TEXT NOT NULL REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
  entity          TEXT NOT NULL,
  reason_code     TEXT NOT NULL,
  field_name      TEXT,
  source_path     TEXT,
  offending_value TEXT,
  detail          TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sd_incident (
  doc_id        TEXT PRIMARY KEY REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
  source_format TEXT NOT NULL,
  record_root   TEXT NOT NULL,
  incident_id TEXT NOT NULL,
  status TEXT,
  severity BIGINT,
  reported_date DATE,
  closed_date DATE,
  variable      JSONB NOT NULL,
  fulltext      JSONB NOT NULL
);

