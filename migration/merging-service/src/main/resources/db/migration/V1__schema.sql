-- Replaces the MarkLogic content database for the merge and history services.

-- fn:doc / xdmp:document-insert / collections
CREATE TABLE documents (
  uri          text PRIMARY KEY,
  seq          bigserial NOT NULL,          -- stand-in for cross-document "document order"
  content      xml NOT NULL,
  collections  text[] NOT NULL DEFAULT '{}'
);
CREATE INDEX documents_collections_idx ON documents USING gin (collections);

-- cts:element-value-query(sm:document-uri, ...) over merged documents
CREATE TABLE document_merge_uris (
  doc_uri     text NOT NULL REFERENCES documents (uri) ON DELETE CASCADE,
  source_uri  text NOT NULL,
  PRIMARY KEY (doc_uri, source_uri)
);
CREATE INDEX document_merge_uris_source_idx ON document_merge_uris (source_uri);

-- Triple index: embedded sem:triple elements (doc_uri set), match blocks and PROV-O triples (doc_uri null)
CREATE TABLE triples (
  id               bigserial PRIMARY KEY,
  graph            text NOT NULL,
  doc_uri          text REFERENCES documents (uri) ON DELETE CASCADE,
  subject          text NOT NULL,
  predicate        text NOT NULL,
  object           text NOT NULL,
  object_is_iri    boolean NOT NULL,
  object_datatype  text,
  object_lang      text
);
CREATE INDEX triples_pso_idx ON triples (predicate, subject, object);
CREATE INDEX triples_doc_idx ON triples (doc_uri);
CREATE INDEX triples_object_idx ON triples (object, predicate);

-- /com.marklogic.smart-mastering/options/merging/{name}.xml in mdm-options + mdm-merge-options
CREATE TABLE merge_options (
  name     text PRIMARY KEY,
  uri      text NOT NULL UNIQUE,
  seq      bigserial NOT NULL,
  content  xml NOT NULL
);

-- PROV-XML audit documents in the mdm-auditing collection
CREATE TABLE audit_records (
  uri            text PRIMARY KEY,
  seq            bigserial NOT NULL,
  action         text NOT NULL,
  new_uri        text NOT NULL,              -- auditing:new-uri
  activity_time  timestamptz NOT NULL,       -- prov:wasGeneratedBy/prov:time
  content        xml NOT NULL
);
CREATE INDEX audit_records_new_uri_idx ON audit_records (new_uri);

CREATE TABLE audit_previous_uris (              -- auditing:previous-uri
  audit_uri     text NOT NULL REFERENCES audit_records (uri) ON DELETE CASCADE,
  ord           int  NOT NULL,
  previous_uri  text NOT NULL,
  PRIMARY KEY (audit_uri, ord)
);
CREATE INDEX audit_previous_uris_idx ON audit_previous_uris (previous_uri);

-- xdmp:feature-metric-increment("smartmastering.usage.count")
CREATE TABLE usage_metrics (
  name   text PRIMARY KEY,
  count  bigint NOT NULL DEFAULT 0
);
