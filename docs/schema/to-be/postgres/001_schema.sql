-- To-be relational model for the mastering application (PostgreSQL 16).
-- Derived from docs/schema/as-is/AS-IS.md.  One table per as-is document type; JSONB where the
-- shape is variable (entity bodies, pass-through headers, option documents).
-- Decisions a human still has to make are marked OD-nn (docs/schema/to-be/OPEN-DECISIONS.md).
-- Idempotent on an empty database only: run once.

CREATE SCHEMA mdm;
SET search_path = mdm;

-- ---------------------------------------------------------------- content, merged, archived
-- as-is: one envelope document per URI (content or merged), XML or JSON.  "archived" is not a
-- separate document, it is a collection change, modelled here as lifecycle.
CREATE TABLE document (
    document_id     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    uri             text        NOT NULL UNIQUE,                  -- as-is document URI (OD-06)
    kind            text        NOT NULL CHECK (kind IN ('content', 'merged')),
    source_format   text        NOT NULL CHECK (source_format IN ('xml', 'json')),
    lifecycle       text        NOT NULL DEFAULT 'active' CHECK (lifecycle IN ('active', 'archived')),
    entity_title    text,                                         -- envelope/instance/info/title
    entity_version  text,                                         -- envelope/instance/info/version (text: '1.0' and '1.0.0' both occur)
    headers         jsonb       NOT NULL DEFAULT '{}'::jsonb,     -- envelope/headers, canonical JSON (OD-02)
    instance        jsonb       NOT NULL,                         -- envelope/instance, canonical JSON (OD-01, OD-13)
    attachments     jsonb,                                        -- envelope/attachments when present
    source_xml      xml,                                          -- verbatim source when source_format = 'xml' (OD-01)
    content_sha256  char(64)    NOT NULL,                         -- of the source bytes, for reconciliation
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT document_xml_kept CHECK ((source_format = 'xml') = (source_xml IS NOT NULL)),
    CONSTRAINT document_headers_object CHECK (jsonb_typeof(headers) = 'object'),
    CONSTRAINT document_instance_object CHECK (jsonb_typeof(instance) = 'object')
);
CREATE INDEX document_kind_lifecycle_idx ON document (kind, lifecycle);
CREATE INDEX document_instance_gin ON document USING gin (instance jsonb_path_ops);
CREATE INDEX document_headers_gin ON document USING gin (headers jsonb_path_ops);

-- as-is: collection membership (mdm-content, mdm-merged, mdm-archived, custom collections added
-- by on-merge / on-archive / on-no-match rules).  Kept as rows because options can add any name (OD-05).
CREATE TABLE document_collection (
    document_id bigint NOT NULL REFERENCES document ON DELETE CASCADE,
    collection  text   NOT NULL,
    PRIMARY KEY (document_id, collection)
);
CREATE INDEX document_collection_name_idx ON document_collection (collection);

-- as-is: document-level permissions (role + capability).  Merged documents receive the union of
-- their sources' permissions (OD-04).
CREATE TABLE document_permission (
    document_id bigint NOT NULL REFERENCES document ON DELETE CASCADE,
    role_name   text   NOT NULL,
    capability  text   NOT NULL CHECK (capability IN ('read', 'insert', 'update', 'node-update', 'execute')),
    PRIMARY KEY (document_id, role_name, capability)
);

-- as-is: envelope/headers/sources/source (XML) or envelope/headers/sources[] (JSON).
CREATE TABLE document_source (
    document_id   bigint NOT NULL REFERENCES document ON DELETE CASCADE,
    ordinal       int    NOT NULL,
    name          text,
    import_id     text,
    source_user   text,
    source_ts     timestamptz,          -- parsed dateTime; null when absent or not ISO-8601 (OD-14)
    source_ts_raw text,                 -- value exactly as loaded
    extra         jsonb NOT NULL DEFAULT '{}'::jsonb,   -- any other child of the source entry
    PRIMARY KEY (document_id, ordinal)
);
CREATE INDEX document_source_name_idx ON document_source (name);

-- as-is: envelope/headers/id (0..n per document; sm:id in XML).
CREATE TABLE document_header_id (
    document_id bigint NOT NULL REFERENCES document ON DELETE CASCADE,
    ordinal     int    NOT NULL,
    header_id   text   NOT NULL,
    PRIMARY KEY (document_id, ordinal)
);
CREATE INDEX document_header_id_idx ON document_header_id (header_id);

-- as-is: triples embedded in the envelope (es:triples/sem:triple, JSON "triple" array) (OD-03).
CREATE TABLE document_triple (
    triple_id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id     bigint NOT NULL REFERENCES document ON DELETE CASCADE,
    ordinal         int    NOT NULL,
    subject         text   NOT NULL,
    predicate       text   NOT NULL,
    object          text   NOT NULL,
    object_datatype text,               -- null = IRI or untyped literal (the source does not distinguish)
    object_lang     text,
    UNIQUE (document_id, ordinal)
);
CREATE INDEX document_triple_spo_idx ON document_triple (subject, predicate);
CREATE INDEX document_triple_po_idx ON document_triple (predicate, object);

-- as-is: merged document headers/merges/document-uri(+ last-merge) and headers/id, merge-options.
CREATE TABLE merge (
    document_id            bigint PRIMARY KEY REFERENCES document ON DELETE CASCADE,
    merge_id               text NOT NULL,                 -- headers/id; also the URI stem
    merge_options_uri      text,                          -- headers/merge-options/value when it is a URI
    merge_options_inline   bytea,                         -- ... or the hex-encoded zip of in-memory options (OD-07)
    CONSTRAINT merge_options_ref CHECK (merge_options_uri IS NULL OR merge_options_inline IS NULL)
);
CREATE TABLE merge_member (
    document_id        bigint NOT NULL REFERENCES merge ON DELETE CASCADE,
    source_uri         text   NOT NULL,                   -- soft reference: a source may itself be deleted
    source_document_id bigint REFERENCES document ON DELETE SET NULL,
    last_merge         timestamptz,
    PRIMARY KEY (document_id, source_uri)
);
CREATE INDEX merge_member_source_uri_idx ON merge_member (source_uri);

-- ---------------------------------------------------------------- options
CREATE TABLE match_options (
    name          text PRIMARY KEY,                       -- URI stem under /com.marklogic.smart-mastering/options/algorithms/
    uri           text NOT NULL UNIQUE,
    source_format text NOT NULL CHECK (source_format IN ('xml', 'json')),
    target_entity text,
    max_scan      int,
    options       jsonb NOT NULL,                         -- whole document, canonical JSON (OD-07)
    source_xml    xml,
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT match_options_xml_kept CHECK ((source_format = 'xml') = (source_xml IS NOT NULL))
);
CREATE TABLE match_property (
    options_name    text NOT NULL REFERENCES match_options ON DELETE CASCADE,
    ordinal         int  NOT NULL,
    name            text,
    namespace       text,
    localname       text,
    path            text,
    index_reference jsonb,                                -- cts:*-reference: the range index the algorithm relies on (OD-10)
    PRIMARY KEY (options_name, ordinal)
);
CREATE TABLE match_threshold (
    options_name text    NOT NULL REFERENCES match_options ON DELETE CASCADE,
    ordinal      int     NOT NULL,
    label        text,
    above        numeric,
    action       text,                                    -- merge | notify | custom action name | null
    PRIMARY KEY (options_name, ordinal)
);
CREATE INDEX match_threshold_label_idx ON match_threshold (label);

CREATE TABLE merge_options (
    name               text PRIMARY KEY,                  -- URI stem under /com.marklogic.smart-mastering/options/merging/
    uri                text NOT NULL UNIQUE,
    source_format      text NOT NULL CHECK (source_format IN ('xml', 'json')),
    match_options_name text,                              -- soft reference by name; samples reference names that are not present
    options            jsonb NOT NULL,
    source_xml         xml,
    updated_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT merge_options_xml_kept CHECK ((source_format = 'xml') = (source_xml IS NOT NULL))
);
CREATE TABLE merge_property (
    options_name text NOT NULL REFERENCES merge_options ON DELETE CASCADE,
    ordinal      int  NOT NULL,
    name         text,
    namespace    text,
    localname    text,
    path         text,
    PRIMARY KEY (options_name, ordinal)
);

-- ---------------------------------------------------------------- notifications
CREATE TABLE notification (
    notification_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    uri             text        NOT NULL UNIQUE,          -- /com.marklogic.smart-mastering/matcher/notifications/<md5>.xml
    threshold_label text        NOT NULL,
    status          text        NOT NULL DEFAULT 'unread' CHECK (status IN ('read', 'unread')),
    created_at      timestamptz NOT NULL,                 -- sm:meta/sm:dateTime
    created_by      text        NOT NULL,                 -- sm:meta/sm:user
    collections     text[]      NOT NULL DEFAULT ARRAY['mdm-notification']
);
CREATE INDEX notification_status_idx ON notification (status);
CREATE TABLE notification_document (
    notification_id bigint NOT NULL REFERENCES notification ON DELETE CASCADE,
    document_uri    text   NOT NULL,
    document_id     bigint REFERENCES document ON DELETE SET NULL,
    PRIMARY KEY (notification_id, document_uri)
);
CREATE INDEX notification_document_uri_idx ON notification_document (document_uri);

-- ---------------------------------------------------------------- audit / provenance
CREATE TABLE audit_record (
    audit_id    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    uri         text        NOT NULL UNIQUE,              -- /com.marklogic.smart-mastering/auditing/<action>/<uuid>.xml
    action      text        NOT NULL CHECK (action IN ('merge', 'rollback', 'update')),
    new_uri     text        NOT NULL,
    activity_id text        NOT NULL,
    agent_user  text        NOT NULL,
    occurred_at timestamptz NOT NULL,                     -- prov:wasGeneratedBy/prov:time
    prov_xml    xml                                       -- full PROV-XML document, verbatim (OD-08)
);
CREATE INDEX audit_record_new_uri_idx ON audit_record (new_uri, occurred_at DESC);
CREATE TABLE audit_previous_uri (
    audit_id     bigint NOT NULL REFERENCES audit_record ON DELETE CASCADE,
    previous_uri text   NOT NULL,
    PRIMARY KEY (audit_id, previous_uri)
);
CREATE INDEX audit_previous_uri_idx ON audit_previous_uri (previous_uri);
-- property-level history: prov:hadMember/prov:entity joined to its wasInfluencedBy algorithm.
CREATE TABLE audit_property_value (
    audit_id        bigint NOT NULL REFERENCES audit_record ON DELETE CASCADE,
    ordinal         int    NOT NULL,
    entity_id       text   NOT NULL,                      -- prov:entity/@prov:id
    property_path   text   NOT NULL,                      -- prov:type
    source_name     text,
    source_uri      text   NOT NULL,                      -- prov:location
    value           text,
    algorithm_agent text,                                 -- 'algorithm:<name>;options:<ref>'
    PRIMARY KEY (audit_id, ordinal)
);
CREATE INDEX audit_property_value_source_idx ON audit_property_value (source_uri);

-- ---------------------------------------------------------------- match blocks
-- as-is: two triples per blocked pair (a->b and b->a).  Stored once, ordered (OD-09).
CREATE TABLE match_block (
    uri_a      text        NOT NULL,
    uri_b      text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (uri_a, uri_b),
    CONSTRAINT match_block_ordered CHECK (uri_a < uri_b)
);
CREATE INDEX match_block_b_idx ON match_block (uri_b);

-- as-is: any other managed triple (the PROV-O graph 'mdm-auditing' is constructed by code that
-- nothing in the repo calls).  Kept as a generic table until OD-03 is decided.
CREATE TABLE rdf_triple (
    triple_id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    graph           text NOT NULL DEFAULT 'default',
    subject         text NOT NULL,
    predicate       text NOT NULL,
    object          text NOT NULL,
    object_is_iri   boolean NOT NULL,
    object_datatype text
);
CREATE INDEX rdf_triple_spo_idx ON rdf_triple (graph, subject, predicate);
CREATE INDEX rdf_triple_po_idx ON rdf_triple (predicate, object);

-- ---------------------------------------------------------------- dictionaries, thesauri, models
CREATE TABLE dictionary (
    uri         text PRIMARY KEY,
    collections text[] NOT NULL DEFAULT ARRAY['mdm-options', 'mdm-dictionary']
);
CREATE TABLE dictionary_word (
    dictionary_uri text NOT NULL REFERENCES dictionary ON DELETE CASCADE,
    word           text NOT NULL,
    PRIMARY KEY (dictionary_uri, word)
);
CREATE TABLE thesaurus (
    uri        text PRIMARY KEY,
    source_xml xml  NOT NULL
);
CREATE TABLE thesaurus_entry (
    thesaurus_uri  text NOT NULL REFERENCES thesaurus ON DELETE CASCADE,
    entry_ordinal  int  NOT NULL,
    term           text NOT NULL,
    part_of_speech text,
    PRIMARY KEY (thesaurus_uri, entry_ordinal)
);
CREATE INDEX thesaurus_entry_term_idx ON thesaurus_entry (thesaurus_uri, lower(term));
CREATE TABLE thesaurus_synonym (
    thesaurus_uri   text NOT NULL,
    entry_ordinal   int  NOT NULL,
    synonym_ordinal int  NOT NULL,
    term            text NOT NULL,
    part_of_speech  text,
    PRIMARY KEY (thesaurus_uri, entry_ordinal, synonym_ordinal),
    FOREIGN KEY (thesaurus_uri, entry_ordinal) REFERENCES thesaurus_entry ON DELETE CASCADE
);
CREATE TABLE entity_model (
    uri        text PRIMARY KEY,
    title      text,
    version    text,
    definition jsonb NOT NULL
);
CREATE INDEX entity_model_title_idx ON entity_model (title, version);

-- ---------------------------------------------------------------- staging
-- Raw source records that are not yet in an envelope (examples/*/data, CSV test data).
CREATE TABLE staging_record (
    uri            text PRIMARY KEY,
    source_format  text NOT NULL CHECK (source_format IN ('xml', 'json', 'csv')),
    payload        jsonb NOT NULL,
    source_xml     xml,
    content_sha256 char(64) NOT NULL
);

-- ---------------------------------------------------------------- convenience view
-- The default search scope of the as-is REST options: in mdm-content and not in mdm-archived.
CREATE VIEW searchable_document AS
SELECT d.*
FROM document d
WHERE d.lifecycle = 'active'
  AND EXISTS (SELECT 1 FROM document_collection c WHERE c.document_id = d.document_id AND c.collection = 'mdm-content');
