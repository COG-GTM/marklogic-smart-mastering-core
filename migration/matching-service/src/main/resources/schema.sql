-- Replaces the MarkLogic content database (fn:doc, xdmp:document-insert, collections).
CREATE TABLE IF NOT EXISTS documents (
  uri     TEXT PRIMARY KEY,
  format  TEXT NOT NULL,
  content TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS document_collections (
  uri        TEXT NOT NULL REFERENCES documents(uri) ON DELETE CASCADE,
  collection TEXT NOT NULL,
  PRIMARY KEY (uri, collection)
);
-- Replaces range indexes / lexicons read with cts:values.
CREATE TABLE IF NOT EXISTS document_values (
  uri   TEXT NOT NULL REFERENCES documents(uri) ON DELETE CASCADE,
  name  TEXT NOT NULL,
  value TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS document_values_name ON document_values(name);
-- Replaces /com.marklogic.smart-mastering/options/algorithms/{name}.xml documents.
CREATE TABLE IF NOT EXISTS match_options (
  name    TEXT PRIMARY KEY,
  content TEXT NOT NULL
);
-- Replaces the managed RDF triples <uri1> match-block <uri2>.
CREATE TABLE IF NOT EXISTS match_blocks (
  uri1 TEXT NOT NULL,
  uri2 TEXT NOT NULL,
  PRIMARY KEY (uri1, uri2)
);
-- Replaces spell:make-dictionary documents.
CREATE TABLE IF NOT EXISTS dictionaries (
  uri TEXT PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS dictionary_words (
  uri  TEXT NOT NULL REFERENCES dictionaries(uri) ON DELETE CASCADE,
  word TEXT NOT NULL
);
-- Replaces xdmp:feature-metric-* usage counters.
CREATE TABLE IF NOT EXISTS usage_metrics (
  name  TEXT PRIMARY KEY,
  count BIGINT NOT NULL
);
