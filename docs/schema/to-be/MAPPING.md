# Field-by-field mapping: as-is to to-be (generated)

Rendered from [`field-mapping.psv`](field-mapping.psv) by `docs/schema/scripts/check_mapping.py`, which also checks every target against the DDL and the index mappings. Edit the `.psv`, not this file.

83 rows. 141 of 141 DDL columns and 43 of 43 index fields are the target of at least one row. 58 rows depend on an open decision.


## content

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI | string, 1 | `document.uri` | `mdm-content.uri`<br>`mdm-content._id` | unchanged; also the OpenSearch document id | [OD-06](OPEN-DECISIONS.md#od-06) |
| (technical) | - | `document.document_id`<br>`document.content_sha256`<br>`document.created_at`<br>`document.updated_at` | `mdm-content.updated_at` | surrogate key, checksum of the source bytes and timestamps added by the target; none exists as-is | [OD-06](OPEN-DECISIONS.md#od-06) |
| collection membership | string, 0..n | `document_collection.document_id`<br>`document_collection.collection` | `mdm-content.collections` | one row per collection | [OD-05](OPEN-DECISIONS.md#od-05) |
| collection mdm-archived (archived state) | collection, 0..1 | `document.lifecycle` | `mdm-content.lifecycle` | 'archived' when the document is in the archived collection, else 'active' | [OD-05](OPEN-DECISIONS.md#od-05) |
| permissions (role, capability) | pair, 0..n | `document_permission.document_id`<br>`document_permission.role_name`<br>`document_permission.capability` | - | one row per permission; no sample carries permissions | [OD-04](OPEN-DECISIONS.md#od-04) |
| document format (XML or JSON) | - | `document.source_format`<br>`document.source_xml` | `mdm-content.source_format` | XML kept verbatim in source_xml and converted to canonical JSON for headers and instance | [OD-01](OPEN-DECISIONS.md#od-01) |
| envelope/headers | object, 0..1 | `document.headers` | `mdm-content.headers` | canonical JSON; flat_object in OpenSearch | [OD-02](OPEN-DECISIONS.md#od-02) |
| envelope/headers/id | string, 0..n | `document_header_id.document_id`<br>`document_header_id.ordinal`<br>`document_header_id.header_id` | `mdm-content.header_ids` | one row per id, order kept |  |
| envelope/headers/sources/source/name | string, 0..1 per source | `document_source.document_id`<br>`document_source.ordinal`<br>`document_source.name` | `mdm-content.sources.name` | XML sources/source and JSON sources[] both become one row per source | [OD-01](OPEN-DECISIONS.md#od-01) |
| envelope/headers/sources/source/import-id | string, 0..1 per source | `document_source.import_id` | `mdm-content.sources.import_id` | unchanged |  |
| envelope/headers/sources/source/user | string, 0..1 per source | `document_source.source_user` | `mdm-content.sources.user` | unchanged |  |
| envelope/headers/sources/source/dateTime | dateTime string, 0..1 per source | `document_source.source_ts`<br>`document_source.source_ts_raw` | `mdm-content.sources.ts` | parsed to timestamptz when ISO-8601; raw string always kept | [OD-14](OPEN-DECISIONS.md#od-14) |
| envelope/headers/sources/source/\* (other children) | variable | `document_source.extra` | - | kept as JSON; also present in document.headers |  |
| envelope/triples/sem:triple/sem:subject | IRI string, 1 per triple | `document_triple.triple_id`<br>`document_triple.document_id`<br>`document_triple.ordinal`<br>`document_triple.subject` | `mdm-content.triples.subject` | one row per embedded triple | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/triples/sem:triple/sem:predicate | IRI string, 1 per triple | `document_triple.predicate` | `mdm-content.triples.predicate` | unchanged | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/triples/sem:triple/sem:object | IRI or literal, 1 per triple | `document_triple.object` | `mdm-content.triples.object` | JSON object {value, datatype} is split into object and object_datatype | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/triples/sem:triple/sem:object/@datatype | IRI string, 0..1 | `document_triple.object_datatype` | `mdm-content.triples.datatype` | unchanged | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/triples/sem:triple/sem:object/@xml:lang | string, 0..1 | `document_triple.object_lang` | - | unchanged; not in samples | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/instance/info/title | string, 0..1 | `document.entity_title` | `mdm-content.entity_title` | unchanged | [OD-13](OPEN-DECISIONS.md#od-13) |
| envelope/instance/info/version | string, 0..1 | `document.entity_version` | `mdm-content.entity_version` | kept as text | [OD-14](OPEN-DECISIONS.md#od-14) |
| envelope/instance/\* (entity body) | variable | `document.instance` | `mdm-content.instance`<br>`mdm-content.all_text` | canonical JSON in JSONB; flat_object plus a full-text field in OpenSearch | [OD-13](OPEN-DECISIONS.md#od-13) |
| instance properties named by a match options property-def | scalar, 0..n | `document.instance` | `mdm-content.match_values.*` | every value of that property name copied to match_values.<localname> | [OD-10](OPEN-DECISIONS.md#od-10) |
| envelope/attachments | variable, 0..1 | `document.attachments` | - | canonical JSON when present | [OD-02](OPEN-DECISIONS.md#od-02) |

## merged

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| merged document (same envelope as content) | - | `document.kind` | `mdm-content.kind` | 'merged' when headers/merges is present |  |
| envelope/headers/id | string, 1 | `merge.document_id`<br>`merge.merge_id` | `mdm-content.merge.id` | also the URI stem | [OD-06](OPEN-DECISIONS.md#od-06) |
| envelope/headers/merges/document-uri | string (document URI), 1..n | `merge_member.document_id`<br>`merge_member.source_uri`<br>`merge_member.source_document_id` | `mdm-content.merge.source_uris` | one row per source; source_document_id resolved when the source still exists |  |
| envelope/headers/merges/document-uri/@last-merge | dateTime, 1 | `merge_member.last_merge` | `mdm-content.merge.last_merge` | XML attribute and JSON sibling property both map here |  |
| envelope/headers/sources/source | object, 0..n | `document_source.name` | `mdm-content.sources.name` | same as content |  |
| envelope/headers/merge-options/value | string, 1 | `merge.merge_options_uri`<br>`merge.merge_options_inline` | - | URI when the options were stored; decoded bytes when the value is a hex-encoded zip | [OD-07](OPEN-DECISIONS.md#od-07) |
| envelope/headers/\* | variable | `document.headers` | `mdm-content.headers` | same as content | [OD-02](OPEN-DECISIONS.md#od-02) |
| envelope/triples | sem:triple\* | `document_triple.subject` | `mdm-content.triples.subject` | same as content | [OD-03](OPEN-DECISIONS.md#od-03) |
| envelope/instance/info | object, 0..1 | `document.entity_title`<br>`document.entity_version` | `mdm-content.entity_title`<br>`mdm-content.entity_version` | same as content |  |
| envelope/instance/\* | variable | `document.instance` | `mdm-content.instance` | same as content | [OD-13](OPEN-DECISIONS.md#od-13) |

## match_options

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI and name | string, 1 | `match_options.uri`<br>`match_options.name` | - | name = URI stem under /com.marklogic.smart-mastering/options/algorithms/ | [OD-06](OPEN-DECISIONS.md#od-06) |
| whole document | XML | `match_options.options`<br>`match_options.source_xml`<br>`match_options.source_format`<br>`match_options.updated_at` | - | canonical JSON plus verbatim XML | [OD-07](OPEN-DECISIONS.md#od-07) |
| property-defs/property (@name, @namespace, @localname, @path) | attributes, 0..n | `match_property.options_name`<br>`match_property.ordinal`<br>`match_property.name`<br>`match_property.namespace`<br>`match_property.localname`<br>`match_property.path` | - | one row per property |  |
| property-defs/property/cts:\*-reference | range index reference, 0..1 | `match_property.index_reference` | `mdm-content.match_values.*` | kept as JSON; the index it names becomes a match_values field | [OD-10](OPEN-DECISIONS.md#od-10) |
| thresholds/threshold (@label, @above, @action) | attributes or child elements, 0..n | `match_threshold.options_name`<br>`match_threshold.ordinal`<br>`match_threshold.label`<br>`match_threshold.above`<br>`match_threshold.action` | - | one row per threshold; above cast to numeric |  |
| target-entity | string, 0..1 | `match_options.target_entity` | - | unchanged | [OD-13](OPEN-DECISIONS.md#od-13) |
| tuning/max-scan | integer, 0..1 | `match_options.max_scan` | - | cast to int |  |
| algorithms, scoring, actions, collections | variable | `match_options.options` | - | stay in the JSON document; custom algorithms name XQuery/JavaScript modules | [OD-15](OPEN-DECISIONS.md#od-15) |

## merge_options

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI and name | string, 1 | `merge_options.uri`<br>`merge_options.name` | - | name = URI stem under /com.marklogic.smart-mastering/options/merging/ | [OD-06](OPEN-DECISIONS.md#od-06) |
| whole document | XML | `merge_options.options`<br>`merge_options.source_xml`<br>`merge_options.source_format`<br>`merge_options.updated_at` | - | canonical JSON plus verbatim XML | [OD-07](OPEN-DECISIONS.md#od-07) |
| match-options | string (match options name), 0..1 | `merge_options.match_options_name` | - | soft reference, not a foreign key | [OD-07](OPEN-DECISIONS.md#od-07) |
| property-defs/property (@name, @namespace, @localname, @path) | attributes, 0..n | `merge_property.options_name`<br>`merge_property.ordinal`<br>`merge_property.name`<br>`merge_property.namespace`<br>`merge_property.localname`<br>`merge_property.path` | - | one row per property |  |
| algorithms, merging, triple-merge, collections | variable | `merge_options.options` | - | stay in the JSON document; custom algorithms name XQuery/JavaScript modules | [OD-15](OPEN-DECISIONS.md#od-15) |

## notification

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI | string, 1 | `notification.notification_id`<br>`notification.uri` | `mdm-notification.uri` | unchanged | [OD-06](OPEN-DECISIONS.md#od-06) |
| sm:notification/sm:meta/sm:dateTime | dateTime, 1 | `notification.created_at` | `mdm-notification.created_at` | unchanged |  |
| sm:notification/sm:meta/sm:user | string, 1 | `notification.created_by` | `mdm-notification.created_by` | MarkLogic user name | [OD-04](OPEN-DECISIONS.md#od-04) |
| sm:notification/sm:meta/sm:status | enum read or unread, 1 | `notification.status` | `mdm-notification.status` | CHECK constraint |  |
| sm:notification/sm:threshold-label | string, 1 | `notification.threshold_label` | `mdm-notification.threshold_label` | unchanged |  |
| sm:notification/sm:document-uris/sm:document-uri | string (document URI), 1..n | `notification_document.notification_id`<br>`notification_document.document_uri`<br>`notification_document.document_id` | `mdm-notification.document_uris` | one row per URI; document_id resolved when the document exists |  |
| sm:notification/sm:extractions | derived, 0..n | - | - | not stored as-is; computed at read time from the referenced documents |  |
| collection membership | string, 1..n | `notification.collections` | `mdm-notification.collections` | defaults to mdm-notification | [OD-05](OPEN-DECISIONS.md#od-05) |

## audit

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI | string, 1 | `audit_record.audit_id`<br>`audit_record.uri` | `mdm-audit.uri` | unchanged | [OD-06](OPEN-DECISIONS.md#od-06) |
| prov:document (whole) | XML | `audit_record.prov_xml` | - | verbatim PROV-XML | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/auditing:new-uri | string (document URI), 1 | `audit_record.new_uri` | `mdm-audit.new_uri` | unchanged |  |
| prov:document/auditing:previous-uri | string (document URI), 0..n | `audit_previous_uri.audit_id`<br>`audit_previous_uri.previous_uri` | `mdm-audit.previous_uris` | one row per URI |  |
| prov:document/prov:activity/@prov:id | IRI string, 1 | `audit_record.activity_id` | `mdm-audit.activity_id` | unchanged |  |
| prov:document/prov:activity/prov:type | enum merge or rollback, 1 | `audit_record.action` | `mdm-audit.action` | CHECK constraint (also allows 'update', declared in code as UPDATE-ACTION) |  |
| prov:document/prov:activity/prov:label | string, 1 | `audit_record.prov_xml` | - | derivable from action and agent_user | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:collection | object, 1..n | `audit_record.prov_xml` | - | duplicates new_uri and previous_uri | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:wasDerivedFrom | object, 0..n | `audit_record.prov_xml` | - | derivable from the rows above | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:agent | object, 1 | `audit_record.agent_user` | `mdm-audit.agent_user` | foaf:accountName | [OD-04](OPEN-DECISIONS.md#od-04) |
| prov:document/prov:wasAttributedTo | object, 1 | `audit_record.prov_xml` | - | derivable | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:wasGeneratedBy/prov:time | dateTime, 1 | `audit_record.occurred_at` | `mdm-audit.occurred_at` | unchanged |  |
| prov:document/prov:hadMember/prov:entity | object, 0..n | `audit_property_value.audit_id`<br>`audit_property_value.ordinal`<br>`audit_property_value.entity_id`<br>`audit_property_value.property_path`<br>`audit_property_value.source_name`<br>`audit_property_value.source_uri`<br>`audit_property_value.value` | `mdm-audit.property_values.property_path`<br>`mdm-audit.property_values.source_name`<br>`mdm-audit.property_values.source_uri`<br>`mdm-audit.property_values.value` | one row per surviving property value per source | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:wasInfluencedBy | object, 0..n | `audit_property_value.algorithm_agent` | `mdm-audit.property_values.algorithm_agent` | joined to the property value it refers to | [OD-08](OPEN-DECISIONS.md#od-08) |
| prov:document/prov:softwareAgent | object, 0..n | `audit_property_value.algorithm_agent` | `mdm-audit.property_values.algorithm_agent` | the agent id string carries name and options reference | [OD-08](OPEN-DECISIONS.md#od-08) |

## block

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| triple(subject=uri1, predicate=match-block, object=uri2) | IRI, IRI, IRI; 2 per blocked pair | `match_block.uri_a`<br>`match_block.uri_b`<br>`match_block.created_at` | - | the two directed triples become one ordered row | [OD-09](OPEN-DECISIONS.md#od-09) |

## triples

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| PROV-O managed triples in graph mdm-auditing | triple | `rdf_triple.triple_id`<br>`rdf_triple.graph`<br>`rdf_triple.subject`<br>`rdf_triple.predicate`<br>`rdf_triple.object`<br>`rdf_triple.object_is_iri`<br>`rdf_triple.object_datatype` | - | generic triple row; the code that builds them has no caller in the repo | [OD-03](OPEN-DECISIONS.md#od-03) |

## dictionary

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI | string, 1 | `dictionary.uri` | - | unchanged | [OD-11](OPEN-DECISIONS.md#od-11) |
| dictionary/word | string, 0..n | `dictionary_word.dictionary_uri`<br>`dictionary_word.word` | - | one row per word | [OD-11](OPEN-DECISIONS.md#od-11) |
| collection membership | string, 2 | `dictionary.collections` | - | defaults to mdm-options, mdm-dictionary | [OD-05](OPEN-DECISIONS.md#od-05) |

## thesaurus

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| document URI and whole document | XML | `thesaurus.uri`<br>`thesaurus.source_xml` | - | verbatim XML | [OD-11](OPEN-DECISIONS.md#od-11) |
| thsr:thesaurus/thsr:entry/thsr:term | string, 1 per entry | `thesaurus_entry.thesaurus_uri`<br>`thesaurus_entry.entry_ordinal`<br>`thesaurus_entry.term`<br>`thesaurus_entry.part_of_speech` | - | one row per entry | [OD-11](OPEN-DECISIONS.md#od-11) |
| thsr:thesaurus/thsr:entry/thsr:synonym | object, 0..n per entry | `thesaurus_synonym.thesaurus_uri`<br>`thesaurus_synonym.entry_ordinal`<br>`thesaurus_synonym.synonym_ordinal`<br>`thesaurus_synonym.term`<br>`thesaurus_synonym.part_of_speech` | - | one row per synonym | [OD-11](OPEN-DECISIONS.md#od-11) |

## entity_model

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| model descriptor | JSON | `entity_model.uri`<br>`entity_model.title`<br>`entity_model.version`<br>`entity_model.definition` | - | whole descriptor in JSONB | [OD-13](OPEN-DECISIONS.md#od-13) |

## raw_record

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| raw source record | XML, JSON or CSV row | `staging_record.uri`<br>`staging_record.source_format`<br>`staging_record.payload`<br>`staging_record.source_xml`<br>`staging_record.content_sha256` | - | staging only; not an as-is application document |  |

## config

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| range-element-index PersonGivenName, PersonSurName (string, collation //S1) | database index | - | `mdm-content.match_values.*` | keyword with the collation_s1 normalizer (lowercase, asciifolding) | [OD-10](OPEN-DECISIONS.md#od-10) |
| search option: in mdm-content and not in mdm-archived | REST search options | `searchable_document (view)` | `mdm-content.collections`<br>`mdm-content.lifecycle` | a view in PostgreSQL, a filter in OpenSearch | [OD-05](OPEN-DECISIONS.md#od-05) |
| schema-database, schemas database search flags, REST API settings | server settings | - | - | no data-model equivalent; belongs to the service tier |  |

## locks

| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |
|---|---|---|---|---|---|
| /com.marklogic.smart-mastering/query-lock/<values> and document URI locks | xdmp:lock-for-update | - | - | no table; transaction or advisory locks | [OD-12](OPEN-DECISIONS.md#od-12) |
