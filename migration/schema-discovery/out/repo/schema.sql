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

CREATE TABLE IF NOT EXISTS sd_person (
  doc_id        TEXT PRIMARY KEY REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
  source_format TEXT NOT NULL,
  record_root   TEXT NOT NULL,
  person_id TEXT,
  surname TEXT,
  given_name TEXT,
  birth_date DATE,
  sex TEXT,
  case_amount NUMERIC,
  case_start_date DATE,
  identification_id TEXT,
  state TEXT,
  city TEXT,
  postal_code TEXT,
  revenue NUMERIC,
  variable      JSONB NOT NULL,
  fulltext      JSONB NOT NULL
);

CREATE TABLE IF NOT EXISTS sd_organization (
  doc_id        TEXT PRIMARY KEY REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
  source_format TEXT NOT NULL,
  record_root   TEXT NOT NULL,
  name TEXT NOT NULL,
  org_type TEXT,
  legal_form TEXT,
  primary_phone TEXT,
  variable      JSONB NOT NULL,
  fulltext      JSONB NOT NULL
);

