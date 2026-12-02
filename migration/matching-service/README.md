# matching-service

The Smart Mastering `sm-match` REST service and the XQuery matching libraries behind it
(`matcher.xqy`, `matcher-impl/`, `algorithms/`), migrated out of MarkLogic into a standalone Java service:

- **Spring Boot 3.5 / Java 21** for the service,
- **PostgreSQL** as the document store (documents, match options, match blocks, dictionaries, usage counter),
- **OpenSearch** as the search index (candidate count and ranked, paged candidate search).

This directory is a self-contained Maven project. It does not use, and is not wired into, the repository's
Gradle build.

- [INVENTORY.md](INVENTORY.md): every XQuery module involved, each MarkLogic built-in it uses, and its
  replacement.
- [Behaviour not reproduced](#behaviour-not-reproduced): what differs from MarkLogic.

## Flow

```mermaid
flowchart TD
    C[Client] -->|"GET / POST / PUT /v1/resources/sm-match<br/>rs:uri, rs:options, rs:start, rs:pageLength, rs:includeMatches"| R[SmMatchController]
    R -->|"document in body, else rs:uri"| D[(PostgreSQL<br/>documents)]
    R -->|"rs:options name, else options in body"| O[(PostgreSQL<br/>match_options)]
    R -->|"400 when the document or the options are missing,<br/>or includeMatches is not a boolean"| C
    R --> M[Matcher.findDocumentMatchesByOptions]

    M --> T[(PostgreSQL<br/>usage_metrics)]
    M --> CO["Compile options<br/>add / expand / reduce entries sorted by weight,<br/>thresholds, content collections"]
    CO --> A["Algorithms<br/>double-metaphone, thesaurus, zip, standard reduction"]
    A -->|dictionary words, thesaurus entries| D2[(PostgreSQL<br/>dictionaries, documents)]
    CO --> MQ["Match query<br/>OR of the query combinations whose weights<br/>reach the lowest threshold,<br/>AND content collections,<br/>NOT source URI and blocked URIs"]
    MQ -->|blocked URIs| B[(PostgreSQL<br/>match_blocks)]

    MQ -->|"_count (total)"| OS[(OpenSearch<br/>sm-content)]
    MQ -->|"total > 0"| BQ["Boost queries<br/>one weighted query per add / expand / reduce entry"]
    BQ -->|"function_score search<br/>from = start - 1, size = pageLength"| OS
    OS -->|candidate URIs, ranked| S["Score each candidate"]
    S -->|load candidate| D
    S --> SC["score = sum of weights of the boost queries<br/>the candidate satisfies;<br/>drop if below the lowest threshold;<br/>pick threshold label and action;<br/>collect matched node paths if includeMatches"]
    SC -->|"results JSON"| C
```

Writes go to PostgreSQL first and are mirrored to OpenSearch in the same call (`refresh=true`), so a document is
searchable as soon as the write returns. The two stores are not updated atomically: the index change becomes
visible just before the PostgreSQL commit, and there is no job that rebuilds the index from PostgreSQL if the
index is lost.

## Layout

| Path | Contents |
|---|---|
| `src/main/java/.../web` | `SmMatchController` (the port of `sm-match.xqy`), error rendering, support endpoints |
| `src/main/java/.../Matcher.java` | Port of `matcher.xqy` find functions and `matcher-impl.xqy` |
| `src/main/java/.../options` | Options storage, XML/JSON conversion, property resolution (`options-impl.xqy`, `helper-impl.xqy`) |
| `src/main/java/.../algorithms` | `double-metaphone`, `thesaurus`, `zip-match`, standard reduction, algorithm registry |
| `src/main/java/.../query` | The `cts:query` subset as Java records; in-memory `cts:contains` / `cts:walk` |
| `src/main/java/.../search` | OpenSearch index, query DSL translation |
| `src/main/java/.../store` | PostgreSQL stores (documents, blocks, dictionaries, telemetry) |
| `src/main/resources/schema.sql` | PostgreSQL schema, applied at startup |
| `src/test/java/...` | JUnit ports of the `matching` and `matching-json` marklogic-unit-test suites |

## Build and test

Requirements: JDK 21 or later, Maven 3.9+, and a running Docker daemon (Testcontainers starts
`postgres:16-alpine` and `opensearchproject/opensearch:2.19.1`).

```sh
cd migration/matching-service
mvn test
```

The tests read their data straight from the original suite directories
(`src/test/ml-modules/root/test/suites/matching/test-data` and `.../matching-json/test-data`), so there is one
copy of the test data. The location can be overridden with `-Dml.test.suites=/path/to/suites`.

### Ported suites

Every test module of the two suites is one JUnit method with the same name; setup and teardown modules map to
JUnit lifecycle methods. Expected values are unchanged.

| Suite | JUnit class | Test modules ported |
|---|---|---|
| `suites/matching` | `MatchingSuiteTest` | `allow-match`, `block-match`, `block-matches`, `filter-for-required-queries`, `find-document-matches-by-options-name`, `get-blocks-no-uri`, `include-matches`, `match-option-names-as-json`, `match-response`, `match-with-posted-options`, `namespaced-match-response`, `options-to-json`, `results-to-json`, `scoring` (14 of 14) |
| `suites/matching-json` | `MatchingJsonSuiteTest` | `allow-match`, `block-match`, `block-matches`, `filter-for-required-queries`, `find-document-matches-by-options-name`, `get-blocks-no-uri`, `include-matches`, `json-options-round-trip`, `match-response`, `matchViaJSONRest`, `options-to-json`, `results-to-json`, `scoring` (13 of 13) |

How the test idioms were translated:

- `matcher:*` library calls become calls on `Matcher`, `MatchOptionsService` and `BlockStore`; the two tests
  that go through HTTP in MarkLogic (`match-with-posted-options.sjs`, `matchViaJSONRest.sjs`) go through HTTP
  here too.
- Assertions on the `<results>` XML (`$actual/result/@uri`, `fn:count($match/matches/node())`, ...) become
  assertions on the `MatchResults` record, which has the same fields.
- `xdmp:invoke-function` with `different-transaction` is a plain call; each store call commits on its own.
- `$lib:TEST-DATA` in the `matching` suite lists `/source/3/doc4.xml` twice; `map:new` keeps the later entry, so
  that URI holds `no-match.xml`. The port keeps this.
- The `matching` suite saves its options before inserting documents and the `matching-json` suite does the
  opposite; the ports keep each order, because it decides what the double-metaphone dictionaries contain.

## Run

```sh
docker compose up -d          # PostgreSQL on 5432, OpenSearch on 9200
mvn spring-boot:run           # service on 8080
```

Configuration (environment variables, defaults in `application.properties`): `MATCHING_DB_URL`,
`MATCHING_DB_USER`, `MATCHING_DB_PASSWORD`, `MATCHING_OPENSEARCH_URL`, `MATCHING_BIND_ADDRESS`. Request bodies are limited to 10 MB
(`matching.max-request-bytes`) and must carry a `Content-Length`. A document is also refused with 400 when its
flattened form (element text repeated at each ancestor, plus one path per leaf) exceeds 64 million characters,
which a very deep or very wide document can do below the body limit. The compose file
and the defaults are for local development only: OpenSearch runs with its security plugin disabled and the
service has no authentication of its own. For that reason the service and both compose ports listen on
`127.0.0.1` only; set `MATCHING_BIND_ADDRESS` to expose the service once it sits behind access control.

```sh
D=../../src/test/ml-modules/root/test/suites/matching/test-data
for n in 1 2 3; do
  curl -X PUT "localhost:8080/v1/documents?uri=/source/$n/doc$n.xml" \
       -H 'Content-Type: application/xml' --data-binary @$D/doc$n.xml
done
curl -X PUT localhost:8080/v1/match-options/match-test \
     -H 'Content-Type: application/xml' --data-binary @$D/match-options.xml
curl "localhost:8080/v1/resources/sm-match?rs:uri=/source/2/doc2.xml&rs:options=match-test&rs:includeMatches=true"
```

## API

### `GET | POST | PUT /v1/resources/sm-match`

Same contract as `sm-match.xqy`. Parameters may be given with the `rs:` prefix or without it.

| Parameter | Meaning | Default |
|---|---|---|
| `uri` | URI of a stored document to find matches for | none; required unless the body has a document |
| `options` | Name of stored match options | none; required unless the body has options |
| `start` | 1-based index of the first result | `1` |
| `pageLength` | Number of candidates to examine | `tuning/max-scan` of XML options, else `20` |
| `includeMatches` | `true`/`false`/`1`/`0`: list the nodes that matched | `false` |

Body (optional):

- JSON: `{"document": {...}, "options": {...}}`, either property optional.
- XML: a `<document>` root element, optionally containing a `matcher:options` child.

A document in the body wins over `uri`; the `options` parameter wins over options in the body. A body sent
with `GET` is ignored, as in the XQuery, so `GET` needs both `uri` and `options`.

Response:

```json
{"results": {
  "total": "2", "page-length": "200", "start": "1",
  "match-query": {"and-not-query": {"...": "..."}},
  "result": [
    {"uri": "/source/3/doc3.xml", "index": "1", "score": "75",
     "threshold": "Definitive Match", "action": "merge",
     "matches": {"match": ["fn:doc(\"/source/3/doc3.xml\")/es:envelope/es:instance/MDM/Person/PersonType/PersonName/PersonNameType/PersonSurName/text()"]}}
  ]}}
```

Errors use the MarkLogic REST API shape, with the original messages:

| Status | When |
|---|---|
| 400 | No document found for `uri` and none in the body |
| 400 | No options found for `options` and none in the body |
| 400 | `includeMatches` is not a boolean |
| 400 | `start` or `pageLength` is not an integer; options use a feature that is not migrated |
| 405 | `DELETE` |

### Support endpoints

`sm-match` only reads. These endpoints load what it reads; they are not ports of the other Smart Mastering
extensions.

| Endpoint | Purpose |
|---|---|
| `PUT /v1/documents?uri=..&collection=..` | Store and index a document. Without `collection` it goes into `mdm-content`; pass another collection for documents that must not be match candidates (a thesaurus, for example) |
| `GET`, `DELETE /v1/documents?uri=..` | Read or delete a document |
| `PUT /v1/match-options/{name}` | Save match options (XML or JSON body); runs algorithm setup |
| `GET /v1/match-options/{name}[?format=xml]`, `GET /v1/match-options` | Read options as JSON or XML; list names |
| `GET /v1/match-blocks?uri=..`, `PUT`/`DELETE /v1/match-blocks?uri1=..&uri2=..` | List, create, remove match blocks |

## Behaviour not reproduced

No expected result in the ported suites was changed, and all 27 ported tests pass. The differences below are
outside what those suites assert, or are places where MarkLogic's behaviour could not be determined from the
sources in this repository. Items marked *unverified* are assumptions about MarkLogic that were not checked
against a running MarkLogic server.

### Search and scoring

1. **`cts:search` relevance order.** MarkLogic orders candidates by its `score-simple` relevance score of the
   boost query. Here candidates are ordered by the sum of the weights of the boost queries they satisfy, then
   by URI. The two orders can differ, which matters only when there are more candidates than `pageLength`: a
   different set of candidates can land on a page. The `score` attribute itself is not affected, because (as in
   the XQuery) it is recomputed per candidate from the option weights and never taken from the search engine.
2. **Weight limits.** MarkLogic documents that query weights are clamped to the range -64..64 for relevance.
   Weights are used as given here. *Unverified* whether the clamp is visible in the `score` attribute.
3. **`total` is exact.** `xdmp:estimate` is an unfiltered index estimate; `_count` on the same query is exact.
   For value queries the two agree.
4. **Query size limits.** OpenSearch rejects `start + pageLength - 1 > 10000` (`index.max_result_window`).
   The match query is an OR over every combination of rules that reaches the lowest threshold, as in the
   XQuery; options with many low-weight rules can produce more clauses than OpenSearch allows
   (`indices.query.bool.max_clause_count`, 1024 by default), and the request then fails. Raise that setting or
   simplify the options. Enumerating the combinations is exponential, as in the XQuery; options that need more
   than 1,000,000 enumeration steps, that yield more than 10,000 combinations, or that have more than
   1,000 rules below the lowest threshold, are rejected with 400, as is a match whose query would hold more than
   200,000 values or 16 million characters of values.
5. **Value query text matching.** `cts:element-value-query` / `cts:json-property-value-query` with
   `"case-insensitive"` are reproduced as: equal after lower-casing and collapsing whitespace. MarkLogic
   additionally tokenizes the value and, depending on the text and database settings, can ignore diacritics and
   punctuation and apply stemming or language rules; none of that is reproduced.
6. **Wildcards.** `*` and `?` are wildcards only in the pattern the `zip-match` algorithm builds
   (`12345-*`); in every other value they are literal characters. In MarkLogic, whether such characters act as
   wildcards in any value query depends on the database's wildcard index settings.
7. **Range queries.** A property with an index reference is compared without a range index: by exact numeric
   value for numeric scalar types (no float rounding); for strings, case- and diacritic-insensitively when the collation URI has strength
   `/S1`, case-insensitively for `/S2`, exactly otherwise; other scalar types (dates, ...) by exact text. Full
   collation rules are not implemented. Only element and JSON property references are supported; options with
   path or field references are rejected with 400.
8. **Instance scope for range queries.** Every query, including range queries, is restricted to nodes inside
   the instance when candidates are selected and when matches are listed. *Unverified* whether MarkLogic applies
   the enclosing `cts:element-query` to a range query in an unfiltered search.
9. **Reduce with no source value.** When the source document has no value for a property of a standard
   reduction, the sub-query matches nothing here. *Unverified* what MarkLogic does with an empty value list.

### Algorithms

10. **`spell:suggest` (double metaphone).** MarkLogic's suggestion distance is proprietary. Here a dictionary
    word is a suggestion when it shares a double-metaphone key (Apache Commons Codec) with the value; its
    distance is 9 per Levenshtein edit, compared with `distance-threshold` (default 100); at most 10 are used.
    Which words are suggested for a given threshold will differ from MarkLogic in general. The suite cases
    (`LINDSEY` / `LYNDSI` / `LYNDSEY`) behave as the suites expect.
11. **Dictionary creation.** MarkLogic builds a missing dictionary in a spawned task from a range-index
    lexicon, and builds an empty one when the index does not exist. Here it is built synchronously while the
    options are saved, from all stored values of the property, index or not, in documents of the format the
    reference names (XML elements or JSON properties). As in MarkLogic, a dictionary is not updated when
    documents change or are deleted afterwards.
12. **`thsr:expand` (thesaurus).** Replaced by an or-query of the original value query and one query for all
    synonyms, both with the expand weight. Because the score adds every weight inside a satisfied boost query, a
    synonym match adds twice the expand weight here. *Unverified* what query shape `thsr:expand` produces and
    therefore what MarkLogic adds. The `filter` child of the expand element is ignored. The suites do not load a
    thesaurus, so this path is not covered by them.
13. **Custom algorithms and actions.** Algorithms defined by `at`/`namespace` pointing to XQuery or JavaScript
    modules cannot run. An algorithm is found by its `function` name among the `MatchAlgorithm` beans
    (`double-metaphone`, `thesaurus`, `zip-match`, `standard-reduction-query`), and only when the algorithm
    has no `at` module; an `expand` that refers to anything else, or a `reduce` that refers to an `at` module,
    is rejected with 400. As in MarkLogic, a `reduce` whose built-in function name does not resolve falls back
    to the standard reduction. Action definitions are stored and returned but never executed (`sm-match` only
    reports the action name).

### Options and response

14. **Entity Services (`target-entity`).** Property resolution through an entity model is not migrated.
    Properties must be declared in `property-defs`; options that set `target-entity` and score a property
    that is not declared there (in `add`, `expand` or a standard reduction) are rejected with 400.
15. **`match-query` in the response.** It is this service's JSON rendering of the query, not MarkLogic's
    serialized `cts:query`. Clients that parse it need to change.
16. **Empty `matches`.** A result with `includeMatches=true` and no matched node is rendered as
    `"matches": null`. *Unverified* how MarkLogic's custom JSON transform renders the empty element.
17. **Matched node paths.** Paths follow the `xdmp:path` form seen in the suite comments
    (`fn:doc("uri")/es:envelope/es:instance/*:MDM/.../text()`); the JSON form
    (`.../text("PersonGivenName")`, with `[n]` appended for the n-th item of an array) is *unverified*.
18. **Index references in options JSON.** Element references are written as
    `{"elementReference": {"namespaceURI", "localname", "scalarType", "collation", "nullable"}}`; only the JSON
    property form is confirmed by the suites.
19. **Options JSON with several actions.** All actions are returned as an array; MarkLogic's transform has no
    array rule for `action`, so its output for more than one is *unverified*.
20. **`lock-on-search` and `$filter-query`.** Both exist on the library functions but `sm-match` never uses
    them (`fn:false()` and `cts:true-query()`); they are not migrated.
21. **Integer parameters.** A non-integer `start` or `pageLength` gives 400 here; in MarkLogic the failed cast
    surfaces as a server error.
22. **Mixed XML and JSON content.** A value query for one format never matches a document of the other. The
    comment in `match-response.xqy` shows MarkLogic returning JSON documents for XML options in an older run;
    the suite's assertions (2 results, not 5) agree with the behaviour here.

### Not part of this migration

Notifications (`notification-impl.xqy`), merging, match-and-merge, history, and the other REST extensions.
Document permissions and REST API authentication are MarkLogic platform features with no counterpart in this
service; put it behind your own access control.
