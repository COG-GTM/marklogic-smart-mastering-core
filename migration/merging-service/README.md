# merging-service

A standalone Spring Boot service, backed by PostgreSQL, that replaces three MarkLogic REST resource
extensions of Smart Mastering and the XQuery libraries behind them:

- `sm-merge` (merge, preview, rollback)
- `sm-history-document`
- `sm-history-properties`

The survivorship rules (which source value wins) and the provenance trail (PROV-XML audit records,
PROV-O triples) that lived in XQuery in the MarkLogic modules database are now Java code and SQL tables.

- [INVENTORY.md](INVENTORY.md): every XQuery module involved, each MarkLogic built-in it uses, and its replacement.
- This project is independent of the Gradle build in the repository root. It only reads the original
  test data from `src/test/ml-modules/root/test/suites`.

## Flow

```mermaid
flowchart TD
    C[Client] -->|"POST/PUT /v1/resources/sm-merge<br/>rs:uri, rs:options or XML body, rs:preview"| MC[SmMergeController]
    C -->|"DELETE /v1/resources/sm-merge<br/>rs:mergedUri, rs:retainAuditTrail"| MC
    C -->|"GET /v1/resources/sm-history-document<br/>GET /v1/resources/sm-history-properties"| HC[SmHistoryController]

    MC --> MS[MergingService<br/>merging.xqy + save/rollback of base.xqy]
    MS -->|read documents, options| ME[MergeEngine<br/>survivorship/merging/base.xqy]

    subgraph Survivorship
      ME --> S1[get-sources / get-instances]
      S1 --> S2[expand merge specs per property and path]
      S2 --> AR{AlgorithmRegistry<br/>function-extension}
      AR -->|standard, name| SA[StandardAlgorithm<br/>source weight, length weight,<br/>timestamp, max-values, max-sources]
      AR -->|registered custom| CA[MergeAlgorithm beans]
      ME --> T[triple merge<br/>SELECT DISTINCT over triples]
      SA --> B[build merged envelope<br/>headers, triples, instance]
      CA --> B
      T --> B
    end

    B --> AT[AuditTrace<br/>PROV-XML with per-property influences]
    B -->|preview| R[merged XML returned]
    AT -->|save| W[(PostgreSQL)]
    MS -->|"save: insert merged doc, archive sources,<br/>audit record, usage counter"| W
    MS -->|"rollback: restore sources, archive or delete merged doc,<br/>rollback audit record, match blocks"| W
    MS -. "optional: merging.auditing.prov-o-enabled" .-> PO[ProvOService<br/>PROV-O triples] --> W

    HC --> HS[HistoryService<br/>auditing/history.xqy]
    HS -->|audit_records, audit_previous_uris| W

    W --- D1[documents + collections]
    W --- D2[triples]
    W --- D3[merge_options]
    W --- D4[audit_records]
```

## REST API

Parameters are accepted with or without the MarkLogic `rs:` prefix.

| Method and path | Parameters | Result |
|---|---|---|
| `POST` or `PUT /v1/resources/sm-merge` | `uri` (repeat), `options` (name) or XML options in the body, `preview=true` | merged `es:envelope` as XML. Without `preview` the merge is saved. |
| `DELETE /v1/resources/sm-merge` | `mergedUri`, `retainAuditTrail` (default true) | `{"success": true}` |
| `GET /v1/resources/sm-history-document` | `uri` | `{"activities": [{"type", "label", "resultUri", "wasDerivedFromUris", "time", "auditUri"}]}` |
| `GET /v1/resources/sm-history-properties` | `uri`, `property` (repeat, optional) | property → value → `{count, details}` |
| `PUT /v1/documents?uri=&collection=` | XML body | loads a source document (stands in for the MarkLogic document API) |
| `GET /v1/documents?uri=` | | stored document |
| `PUT /v1/merge-options?name=` | XML body | stores merge options (stands in for `sm-merge-options`) |

Merge options sent in the body are embedded in the merged document and are limited to 10 MB
(HTTP 400 above that, for previews too); larger options must be stored and passed by name.

Missing required parameters return HTTP 400 with the same messages as the XQuery
(`uri parameter is required`, `mergedUri parameter is required`,
`A valid option parameter or option config in the POST body is required.`).

## Run

Requirements: JDK 17 or later, Maven 3.6+, Docker (tests only).

```bash
cd migration/merging-service
mvn test                      # starts postgres:16-alpine with Testcontainers
mvn spring-boot:run           # needs a database, see below
```

| Variable | Default |
|---|---|
| `MERGING_DB_URL` | `jdbc:postgresql://localhost:5432/merging` |
| `MERGING_DB_USER` | `merging` |
| `MERGING_DB_PASSWORD` | empty; set it to the password of the database user |
| `merging.default-user` | `admin` (user recorded in audit records when the request has none) |
| `merging.auditing.prov-o-enabled` | `false` |

Flyway creates the schema (`src/main/resources/db/migration/V1__schema.sql`) on start.

Custom survivorship functions, which MarkLogic loads from the modules database, are registered in Java:

```java
registry.register("customThing", "http://marklogic.com/smart-mastering/merging", "/custom-merge-xqy.xqy",
    (propertyName, properties, propertySpec) -> ...);
```

The three values are the `function`, `namespace` and `at` attributes of the `<algorithm>` element, so
existing options documents keep working unchanged.

## Tests

The JUnit tests read the test data (`test-data/*.xml`) of the original marklogic-unit-test suites in place
and assert the same expected results. The two large expected documents (`rollback-merge.xqy`,
`multi-merge.xqy`) are parsed out of the original `.xqy` test modules at run time, not copied.

| Original suite | JUnit class | Original test modules | Result |
|---|---|---|---|
| `survivorship` | `SurvivorshipSuiteTest` | 4 | 4 pass |
| `auditing` | `AuditingSuiteTest` | 5 | 5 pass |
| `merging-xml` | `MergingXmlSuiteTest` | 18 | 16 pass, 2 disabled |
| (new) | `RestServicesTest` | | 4 pass: history and rollback over HTTP, required parameters, oversized inline options, telemetry under concurrent merges |
| (new) | `ProvOEnabledTest` | | 1 pass: PROV-O triples with the flag on |
| (new) | `ConstructTypeTest` | | 1 pass: built-in prefixes in audit property types |
| (new) | `InlineOptionsLimitTest` | | 4 pass: size limits of the options archive embedded in a merged document |
| `merging-json` | not ported | | |

Raw output of the last run: [test-output.txt](test-output.txt).

No MarkLogic server was available, so the reference is the expected results written in the original
tests; the service was not compared side by side with a running MarkLogic.

## Behavior that was not reproduced

Expected results were not edited. Where a test could not be ported as written, it is listed here.

### Tests not ported

1. `merging-xml/custom-xqy-action.xqy` and `custom-sjs-action.xqy` (disabled). They call
   `process:process-match-and-merge`, which needs the matcher. The matcher is outside the migrated services.
2. The `merging-json` suite. JSON source documents, JSON merge options
   (`options-to-json`/`options-from-json`) and JSON options in the `sm-merge` body are not implemented;
   the service answers 400 to a JSON body.

### Differences in how ported tests check results

3. **Header order.** `merge-impl:map-to-xml` writes the non-`sm:` headers by iterating `map:keys()`,
   which is hash order in MarkLogic. The expected documents show `shallow, es:unconfigured, custom`; the
   service writes them in first-seen order (`es:unconfigured, shallow, custom`). In `rollback-merge`
   and `multi-merge` the headers after the four `sm:` headers are therefore compared per element name
   (same elements, same order among elements of one name), not by absolute position. Triples and
   instance are compared position by position.
4. **Order across documents.** Document order between different documents is implementation-defined
   in MarkLogic, and `map:keys($lib:TEST-DATA)` is hash order. The expected results list doc2 values
   before doc1 values. The service orders documents by insertion, so the ported setup inserts doc2
   before doc1.
5. **Prefixes.** `test:assert-equal-xml` compares `fn:name` (prefix included); the port compares
   namespace and local name.
6. **Custom modules.** The suite loads `custom-merge-xqy.xqy`, `custom-merge-sjs.sjs`, `combine.xqy`
   and the two custom triple modules into the modules database. The service cannot run XQuery or
   JavaScript, so the tests register Java ports of those functions under the same
   function/namespace/at. The SJS and XQuery variants therefore run the same Java code.
7. **`sm-merge.xqy` existence check.** The test queries `/v1/qbe` for `sm:id`. The port counts rows
   with an SQL `xpath()` query on the `documents` table.

### Service behavior that differs from MarkLogic

8. **PROV-O triples.** `auditing:build-semantic-info` is defined in `auditing/base.xqy` but nothing on
   the merge path calls it, so MarkLogic writes PROV-XML only. It is ported as `ProvOService` and is off
   by default to match; `merging.auditing.prov-o-enabled=true` writes the triples to the `mdm-auditing` graph.
9. **Security.** App-server authentication, roles and document permissions are not migrated. The audit
   user is the servlet remote user, else `merging.default-user`.
10. **`@max-sources` ordering.** `standard.xqy` orders sources by an untyped `@weight`; the service
    compares weights as numbers. Results can differ only when `max-sources` is set and weights differ
    in digit count (for example 9 and 10).
11. **Reference to unsaved options.** For options that have no URI, MarkLogic stores
    `base64(xdmp:describe(options))`; the service stores Base64 of the serialized options. The embedded
    options ZIP round-trips, but its bytes differ from MarkLogic's.
12. **Path headers with several surviving values.** The XQuery puts `map:map` values into element
    content in this case; the service writes the value elements.
13. **Not implemented:** `target-entity` (sub-entity merge through Entity Services), custom
    `on-merge`/`on-archive` collection functions (the default handlers are ported), the
    `match-options` reference, the `sql#rowID` filter of the standard triple merge (no TDE rows exist
    in PostgreSQL), and `xdmp:trace` events.
14. **Locks and ids.** `all-merged` reads `xdmp:transaction-locks`; the service keeps a per-transaction
    write set. Request ids are random.
