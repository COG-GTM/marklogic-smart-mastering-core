# Migration inventory: sm-merge and history services

Scope: the `sm-merge`, `sm-history-document` and `sm-history-properties` REST resource extensions and
every XQuery library they reach. Paths on the left are relative to `src/main/ml-modules`; Java classes
are under `src/main/java/io/smartmastering/merging`. Built-in counts were taken with `grep` over each
module (`prefix:name(` occurrences). Standard `fn:` functions are not listed one by one; they map to
plain Java and to the DOM helpers in `xml/Xml.java`.

## 1. Modules

| # | XQuery module | Lines | Role | Java replacement |
|---|---|---|---|---|
| 1 | `services/sm-merge.xqy` | 77 | REST resource: POST/PUT merge or preview, DELETE rollback | `web/SmMergeController` |
| 2 | `services/sm-history-document.xqy` | 23 | REST resource: document history | `web/SmHistoryController` |
| 3 | `services/sm-history-properties.xqy` | 23 | REST resource: property history | `web/SmHistoryController` |
| 4 | `root/com.marklogic.smart-mastering/merging.xqy` | 176 | Public merging API, delegates to 5-10 | `merge/MergingService` |
| 5 | `.../survivorship/merging/base.xqy` | 2222 | Merge engine: sources, instances, property/header/triple survivorship, envelope construction, save, archive, rollback, audit attachments | `merge/MergeEngine`, `merge/MergingService`, `merge/ObjectsEqual`, `auditing/AuditTrace` |
| 6 | `.../survivorship/merging/standard.xqy` | 395 | Standard survivorship algorithm and standard triple merge | `survivorship/StandardAlgorithm`, `store/TripleStore.distinctDocumentTriples` |
| 7 | `.../survivorship/merging/options.xqy` | 572 | Merge options storage, XML/JSON conversion | `store/OptionsStore`, `model/MergeOptions` (XML only) |
| 8 | `.../survivorship/merging/collections.xqy` | 198 | on-merge / on-archive collection handlers | `merge/CollectionsHandler` (default handlers) |
| 9 | `.../survivorship/merging/property-definition.xqy` | 46 | Builder for the property `map:map` | `model/PropertyDef` |
| 10 | `.../survivorship/merging/name.xqy` | 19 | `name` algorithm, calls `standard` | `survivorship/AlgorithmRegistry` (alias of standard) |
| 11 | `.../auditing/base.xqy` | 491 | PROV-XML audit records, receipt lookups, PROV-O triples | `auditing/AuditTrace`, `store/AuditStore`, `auditing/ProvOService` |
| 12 | `.../auditing/history.xqy` | 136 | Document and property history | `auditing/HistoryService`, `auditing/HistoryValues` |
| 13 | `.../function-extension/base.xqy` | 128 | Looks up custom XQuery/SJS functions in the modules database | `survivorship/AlgorithmRegistry`, `MergeAlgorithm`, `TripleMergeAlgorithm` |
| 14 | `.../matcher-impl/blocks-impl.xqy` | 116 | Match blocks written on rollback (`block-matches`, `get-blocks` only) | `store/TripleStore.blockMatches/getBlocks` |
| 15 | `.../telemetry.xqy` | 27 | Usage counter | `store/UsageMetrics` |
| 16 | `.../constants.xqy` | 65 | Collections, namespaces, action names, predicates | `xml/Ns` |

Modules imported by the above but not migrated, because none of their code runs on these three
resources: `matcher.xqy` and the rest of `matcher-impl/` (only the two block functions are used),
`impl/sm-es-impl.xqy` (only reached through `target-entity` options), `process-records.xqy`.

## 2. MarkLogic built-ins and their replacements

### Documents, collections, transactions

| Built-in | Used in | Replacement |
|---|---|---|
| `fn:doc`, `fn:doc-available` | 5, 7 | `DocumentStore.get/exists`: row of `documents`, `content xml` parsed to a namespace-aware DOM |
| `xdmp:document-insert` | 5, 7, 11 | `DocumentStore.insert`, `OptionsStore.save`, `AuditStore.insert` (`INSERT ... ON CONFLICT DO UPDATE`) |
| `xdmp:document-delete`, `xdmp:node-delete` | 5, 14 | `DELETE` on `documents` / `audit_records` / `triples` |
| `xdmp:document-get-collections`, `xdmp:document-set-collections` | 5 | `documents.collections text[]` |
| `fn:collection`, `cts:collection-query`, `cts:uris` | 5, 7 | `WHERE ? = ANY(collections)` with a GIN index |
| `xdmp:node-uri` | 5, 6, 11, 12 | `StoredDocument.uri()` |
| `xdmp:default-permissions` | 5, 7, 11 | none: document permissions are not migrated (see README) |
| `xdmp:lock-for-update` | 5 | `SELECT ... FOR UPDATE` (`DocumentStore.lockForUpdate`) |
| `xdmp:transaction-locks` | 5 (`all-merged`) | write set kept in `merge/RequestContext` for the Spring transaction |
| `xdmp:database`, `xdmp:database-name` | 7 | none needed (single schema) |
| `xdmp:get-current-user` | 11 | `HttpServletRequest.getRemoteUser()` or `merging.default-user` |
| `xdmp:request` | 11 | random request id in `RequestContext` |
| implicit statement transaction | all | `@Transactional` on `MergingService` methods |

### Search

| Built-in | Used in | Replacement |
|---|---|---|
| `cts:search` + `cts:and-query/or-query/not-query` | 5, 7, 11 | SQL `AND/OR/NOT` |
| `cts:document-query` | 5, 6, 11 | `uri = ANY(?)` |
| `cts:element-value-query` on `sm:document-uri` (`source-of-other-merged-doc`) | 5 | `document_merge_uris` table (indexed on `source_uri`), filled on insert |
| `cts:element-value-query` on `auditing:previous-uri` / `auditing:new-uri` | 11 | `audit_previous_uris` table, `audit_records.new_uri` column |
| `cts:json-property-value-query` | 5, 14 | not ported (JSON documents) |
| `xdmp:estimate`, `xdmp:exists` | 5, 11 | `SELECT EXISTS(...)` |
| `cts:triples` | 14 | `SELECT` on `triples` |

### Semantics (sem:)

| Built-in | Used in | Replacement |
|---|---|---|
| embedded `sem:triple` elements indexed by the triple index | source documents | `DocumentStore.insert` extracts them into `triples(doc_uri, subject, predicate, object, object_is_iri, object_datatype, object_lang)` |
| `sem:sparql('construct { ?s ?p ?o } ...', sem:store((), cts:document-query($uris)))` | 6 | `SELECT DISTINCT ... WHERE doc_uri = ANY(?) ORDER BY predicate, subject, object` with `COLLATE "C"` (the order the expected results show) |
| `sem:triple`, `sem:iri` | 11, 14, 16 | `model/Triple` record |
| `sem:graph-insert` | 11 | `TripleStore.insert(graph, null, triples)` |
| `sem:rdf-insert`, `sem:database-nodes`, `sem:sparql` (blocks) | 14 | `TripleStore.blockMatches/getBlocks` on graph `http://marklogic.com/semantics#default-graph` |
| `sem:uuid-string` | 5, 11 | `java.util.UUID.randomUUID()` |

### Maps, JSON, node construction

| Built-in | Used in | Replacement |
|---|---|---|
| `map:map/new/entry/get/put/with/keys/contains/count` | all | `PropertyDef`, `Source`, `LinkedHashMap` |
| unary minus on a map (`-$map`, inverse map in the tests) | tests | filter on `PropertyDef.name()` |
| `json:object`, `json:array-values`, `json:to-array`, `xdmp:to-json`, `xdmp:from-json` | 3, 5, 6, 8, 12 | `Map`/`List` serialized by Jackson (history responses); JSON document merging not ported |
| `json:config`, `json:transform-to-json`, `json:transform-from-json` | 7 | not ported (JSON options) |
| `object-node {}` for sources | 5 | `model/Source` |
| computed element constructors, `element {fn:node-name()}` | 5 | `Xml.element/add/append` on DOM |
| `mem:replace`, `mem:execute`, `mem:copy`, `mem:transform` (in-memory update library) | 5, 7 | in-place DOM edits on a cloned instance (`MergeEngine.buildInstanceBody`) |
| `xdmp:xslt-eval` | 5 (JSON instance merge) | not ported (JSON documents) |

### Paths and names

| Built-in | Used in | Replacement |
|---|---|---|
| `xdmp:unpath`, `xdmp:with-namespaces` | 5 | `Xml.unpath(path, nsMap, context)`: step-wise evaluation of the simple child paths used in options |
| `xdmp:path` | 5 | `Xml` path builder used for audit `sourceLocation` detail |
| `xdmp:key-from-QName` | 5, 12, 13 | `Xml.clark(QName)` (`{ns}local`) |
| `xdmp:encode-for-NCName`, `xdmp:decode-from-NCName` | 5 | only needed for JSON property names; not ported |
| `xdmp:node-kind` | 6 | `Node.getNodeType()` |
| `fn:deep-equal` | 5, 6 | `Xml.deepEqual` |
| `fn:max`/`order by` on `xs:dateTime` | 5, 6 | `Xml.dateTime`, `Xml.compareDateTime` (`XMLGregorianCalendar`) |
| document order (`<<`, `|`, path results) | 5 | `Xml.compareDocumentOrder`; across documents, insertion sequence `documents.seq` |

### Hashing, encoding, archives

| Built-in | Used in | Replacement |
|---|---|---|
| `xdmp:md5` (preview/merge id from sorted URIs) | 5 | `MessageDigest("MD5")`, same input string (`uri1##uri2`) |
| `xdmp:sha512` (value hash in audit attachments) | 5 | `MessageDigest("SHA-512")` hex |
| `xdmp:base64-encode(xdmp:describe(...))` (reference to unsaved options) | 5 | Base64 of the serialized options |
| `xdmp:zip-create`, `xdmp:zip-get` (options embedded in the merged document as hex) | 5 | `java.util.zip` (`MergeEngine.zipHex/unzipOptions`), same entry name `merge-options.xml` |

### Dynamic code

| Built-in | Used in | Replacement |
|---|---|---|
| `xdmp:function`, `xdmp:apply`, `xdmp:function-module/name/parameter-name`, `xdmp:annotation`, `xdmp:eval`, `xdmp:javascript-eval`, `xdmp:uri-content-type` | 5, 8, 13 | `AlgorithmRegistry.register(function, namespace, at, MergeAlgorithm)` and `registerTriples(...)`. Custom code must be rewritten in Java. |

### Logging and metrics

| Built-in | Used in | Replacement |
|---|---|---|
| `xdmp:trace`, `xdmp:trace-enabled`, `xdmp:log`, `xdmp:describe`, `xdmp:elapsed-time` | 5, 6 | SLF4J debug logging |
| `xdmp:feature-metric-register/increment/status`, `xdmp:set` | 15 | `usage_count_seq` sequence (`UsageMetrics.increment/usageCount`) |

### REST extension framework

| MarkLogic | Replacement |
|---|---|
| `/v1/resources/{name}` routing, `rs:` parameter prefix, `$params` map | Spring MVC controllers on the same paths; `web/Params` reads `rs:name` and `name` |
| `fn:error((),"RESTAPI-SRVEXERR", (400, ...))` | `RestApiException` and `RestErrorHandler` (`{"errorResponse": {...}}`) |
| `document { }` output, `xdmp:to-json` | XML string body, Jackson JSON |

## 3. Storage mapping

| MarkLogic | PostgreSQL (`db/migration/V1__schema.sql`) |
|---|---|
| Content, merged and archived documents; collections | `documents(uri, seq, content xml, collections text[])` |
| Element value index on `sm:document-uri` | `document_merge_uris` |
| Triple index (embedded triples, match blocks, PROV-O graph) | `triples` |
| Options documents `/com.marklogic.smart-mastering/options/merging/{name}.xml` | `merge_options(name, uri, content xml)` |
| PROV-XML documents in `mdm-auditing` | `audit_records(uri, action, new_uri, time, content xml)`, `audit_previous_uris` |
| Feature metrics | `usage_count_seq` (sequence) |
