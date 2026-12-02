# Open design decisions

Each decision below is one a person has to make before the target schema is frozen. The DDL and index mappings in this folder implement the option marked **built here** so that they load and can be validated; that is a working default, not the decision.

Evidence references point at generated files: [`../as-is/AS-IS.md`](../as-is/AS-IS.md), [`../ambiguity/AMBIGUOUS-SCHEMA.md`](../ambiguity/AMBIGUOUS-SCHEMA.md), [`MAPPING.md`](MAPPING.md).

| id | decision | built here |
|---|---|---|
| OD-01 | What happens to XML documents | canonical JSON in JSONB plus the verbatim XML |
| OD-02 | Keep the envelope or split it | split into columns: headers, instance, triples, attachments |
| OD-03 | Where triples live | relational triple tables |
| OD-04 | Document-level permissions | a permission table, not enforced |
| OD-05 | Collections | membership rows plus a lifecycle column |
| OD-06 | Identity: URI or surrogate key | surrogate key, URI kept unique |
| OD-07 | Options documents: XML, JSON, inline | JSONB plus verbatim XML; inline options as bytes |
| OD-08 | Audit and provenance | verbatim PROV-XML plus three query tables |
| OD-09 | Match blocks | one ordered row per pair |
| OD-10 | Range indexes and collation | keyword fields with a lowercase/asciifolding normalizer |
| OD-11 | Dictionaries and thesauri | relational tables, nothing wired into search |
| OD-12 | Locks | not modelled |
| OD-13 | Typed columns per entity | none: one JSONB column, one flat_object field |
| OD-14 | Ambiguous field types and formats | raw value kept; timestamps also parsed |
| OD-15 | Custom algorithm references inside options | stored as data, not resolved |
| OD-16 | Unstructured text fields | carried as text, searchable in all_text |
| OD-17 | Retention of archived documents and rollback data | everything kept |
| OD-18 | Shapes with no sample document | modelled from code, validated with synthetic rows only |

## OD-01
**What happens to XML documents.** Content, options and audit documents are XML or JSON as-is; the same logical field sits at a different path in each form (`xml_json_nesting` in the ambiguity report), and XML carries namespaces that JSON does not.

- (a) Convert XML to one canonical JSON shape at load and drop the XML.
- (b) Convert and also keep the verbatim XML. **Built here** (`document.source_xml`, `match_options.source_xml`, `merge_options.source_xml`, `audit_record.prov_xml`). Validation shows the stored XML is canonically equal to the source files.
- (c) Keep XML as the system of record (`xml` column, XPath) and derive JSON for search only.

Needs a decision on: whether any consumer still needs XML back; how namespaces are represented in canonical JSON (the loader drops them, so two elements with the same local name in different namespaces collide); who owns the conversion rule.

## OD-02
**Keep the envelope or split it.** As-is every content document is an Entity Services envelope: headers, triples, instance, attachments.

- (a) Store the whole envelope in one JSONB column.
- (b) Split into `headers`, `instance`, `attachments` columns and child tables for sources, ids and triples. **Built here.**
- (c) Drop the envelope and model each entity type as its own table (see OD-13).

Needs a decision on: whether pass-through headers (any header the merge options do not name is copied to the merged document) stay free-form.

## OD-03
**Where triples live.** Three kinds exist as-is: triples embedded in envelopes, match-block triples (OD-09), and PROV-O triples in graph `mdm-auditing` built by code that nothing in the repo calls (AS-IS section 6.1).

- (a) Relational tables. **Built here** (`document_triple`, `rdf_triple`).
- (b) A graph or RDF store beside PostgreSQL, if SPARQL over the merged triples is a real requirement.
- (c) Keep embedded triples only as JSON inside the document and drop `rdf_triple`.

Needs a decision on: whether anything queries embedded triples with SPARQL in production; whether the unused PROV-O triples are migrated at all; how triple merge (the default copies every source triple into the merged document) is reproduced.

## OD-04
**Document-level permissions.** Every write uses the caller's default permissions; merged documents get the union of their sources' permissions. No sample file and nothing in `src/main/ml-config` says which roles those are.

- (a) Carry permissions as rows and enforce them with row-level security. `document_permission` is **built here** but nothing enforces it.
- (b) Replace with role checks in the service tier and drop per-document permissions.
- (c) Enforce in both stores (PostgreSQL RLS and an OpenSearch document-level-security filter).

Needs a decision on: the real role model (export it from the source security database); whether notifications, options and audit records need the same control (as-is they also get default permissions; no table is built for that); mapping of MarkLogic users to the new identity provider.

## OD-05
**Collections.** Collections are both type tags (`mdm-content`, `mdm-merged`, `mdm-notification`, ...) and lifecycle state (`mdm-archived`), and every name is overridable or extendable in options (on-merge, on-archive, on-no-match, on-notification rules).

- (a) Membership rows for everything. `document_collection` is **built here**, together with a `lifecycle` column for the archived state.
- (b) Fixed columns only (kind, lifecycle) and drop custom collections.

Needs a decision on: whether custom collection rules are used in production; which of the two representations of "archived" is authoritative.

## OD-06
**Identity.** The URI is the only key as-is. Merged-document and notification URIs are MD5 hashes of the participating URIs; audit URIs are random UUIDs; content URIs are chosen by whatever loaded the data.

- (a) URI as primary key everywhere.
- (b) Surrogate keys, URI kept as a unique column, references by URI kept as soft references. **Built here.**

Needs a decision on: whether URIs survive the migration unchanged (references inside documents, notifications, audit records and blocks are all URIs); whether the MD5 naming rule must be reproduced for idempotency.

## OD-07
**Options documents.** Options are saved as XML; JSON input is converted first. Merge options name their match options by name only, and the samples reference names that are not present. A merged document points at its merge options by URI, or embeds them as a hex-encoded zip when they were passed in memory.

- (a) JSONB plus verbatim XML, name reference not enforced, inline options kept as bytes. **Built here.**
- (b) Fully normalised option tables with foreign keys.
- (c) Versioned options (a merged document should point at the exact version that produced it).

Needs a decision on: the canonical JSON form (XML-derived and native JSON options have different key names, see `only_in_xml` / `only_in_json`); whether to enforce the match-options reference.

## OD-08
**Audit and provenance.** One PROV-XML document per merge or rollback, including one entity per surviving property value per source. No sample exists in the repo.

- (a) Keep the PROV-XML verbatim and extract what is queried (by new URI, previous URI, property history). **Built here.**
- (b) Normalise fully and drop the XML.
- (c) Move to an append-only audit log outside the operational database.

Needs a decision on: retention, immutability requirements, and whether PROV compatibility matters to any consumer.

## OD-09
**Match blocks.** Two directed triples per blocked pair, read with SPARQL.

- (a) One row per unordered pair with `uri_a < uri_b`. **Built here.**
- (b) Two directed rows, as-is.

Needs a decision on: none beyond confirming no consumer depends on direction.

## OD-10
**Range indexes and collation.** `src/main/ml-config` defines two string range indexes with collation `http://marklogic.com/collation//S1`; match options reference further indexes by name. Matching relies on exact value queries scoped to the instance.

- (a) OpenSearch keyword fields with a lowercase + asciifolding normalizer, filled from the property names the match options use. **Built here** (`match_values.*`). Whether this normalizer is equivalent to the S1 collation for the production character set was not tested.
- (b) An ICU collation key field (needs the analysis-icu plugin).
- (c) PostgreSQL expression indexes with an ICU collation on the JSONB paths.

Needs a decision on: the exact collation equivalence; which store answers the candidate search.

## OD-11
**Dictionaries and thesauri.** Double-metaphone expansion uses spelling dictionaries generated from a range index; thesaurus expansion uses MarkLogic thesaurus documents. Neither is written by a REST service in `src/main`.

- (a) Relational tables only. **Built here.** Nothing is wired into OpenSearch.
- (b) OpenSearch synonym filters and a phonetic analyzer (needs the analysis-phonetic plugin; not in the image used for validation).
- (c) Do expansion in the Java tier.

Needs a decision on: where phonetic and synonym expansion run; whether dictionaries are migrated or regenerated.

## OD-12
**Locks.** The code takes write locks on document URIs and on synthetic `query-lock` URIs built from query values, to serialise concurrent match-and-merge runs.

- (a) `SELECT ... FOR UPDATE` on document rows plus advisory locks for the query-value locks.
- (b) A single-writer queue per matching key.

Nothing is **built here**. Needs a decision before the merge write path is designed.

## OD-13
**Typed columns per entity.** The entity body is whatever the source systems send; the application addresses it only through names configured in options.

- (a) One JSONB column and one `flat_object` field, no per-entity mapping. **Built here.**
- (b) Generate typed tables and explicit index mappings per entity type from the Entity Services models.
- (c) Hybrid: JSONB plus generated columns for the properties named in options.

Needs a decision on: which entity types exist in production (the samples are test fixtures); who owns the entity models after migration.

## OD-14
**Ambiguous field types and formats.** The ambiguity report lists fields whose lexical format, native type or presence differs between documents (for example timestamps with different fractional precision, a triple object that is a string in some documents and an object in others, numbers that are JSON numbers in one format and text in the other).

- (a) Keep the raw value; parse into a typed column only where it parses. **Built here** for source timestamps (`source_ts` + `source_ts_raw`).
- (b) Normalise in the loader and reject documents that do not conform.
- (c) Normalise in the loader and quarantine non-conforming documents.

Needs a decision per field marked `yes` in the ambiguity report.

## OD-15
**Custom algorithm references.** Options name XQuery or JavaScript functions (`function`, `namespace`, `at`) that are looked up at run time; the scan counts these dynamic dispatch sites and cannot follow them.

- (a) Keep the references as data and map each one to a Java implementation by name. Stored as data **here**.
- (b) Restrict to a fixed set of built-in algorithms and reject options that name anything else.

Needs a decision on: the inventory of custom modules in production (none are in `src/main`).

## OD-16
**Unstructured text fields.** The ambiguity report marks each field as structured or unstructured. Extraction of structure from the unstructured ones is being built separately (under `migration/schema-discovery/`, not part of this folder).

- (a) Carry as text and index for full-text search. **Built here** (`all_text`).
- (b) Add extracted, typed fields once the extraction output exists.

Needs a decision on: which unstructured fields get extracted columns, and where the extraction output is stored.

## OD-17
**Retention.** Archived source documents and audit records are what make rollback possible; rollback can also be asked to delete the merged document and its audit record.

- (a) Keep everything. **Built here.**
- (b) Retention policy with partitioning or deletion.

Needs a decision on: how long rollback must remain possible.

## OD-18
**Shapes with no sample document.** Notifications, audit records, merged documents, blocks and dictionaries have no sample file in the repo; their shape here comes from the code that constructs them, and the validation exercises those tables and indexes only with synthetic rows that are rolled back.

Needs a decision on: none; it needs data. Export a sample of each type from a real database and re-run `scan_as_is.py`, `scan_ambiguity.py` and `validate.sh` before freezing the DDL.
