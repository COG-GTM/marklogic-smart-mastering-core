# Migration inventory: `sm-match`

What the `sm-match` REST extension depends on inside MarkLogic, and what replaces each piece in this service.
Paths on the left are relative to `src/main/ml-modules/`; `SM` stands for
`root/com.marklogic.smart-mastering`. Java classes are under `src/main/java/org/smartmastering/matching/`.

Status values: **ported** (same behaviour, covered by the ported suites or a direct translation),
**approximated** (works, but MarkLogic's exact behaviour is not reproduced; see
[README: behaviour not reproduced](README.md#behaviour-not-reproduced)), **not migrated** (out of scope or
impossible; the service rejects or ignores it as described).

## 1. Modules

| XQuery module | Role in the match flow | Replacement | Status |
|---|---|---|---|
| `services/sm-match.xqy` | REST resource: GET/POST/PUT run a match, DELETE is 405 | `web/SmMatchController`, `web/RestApiErrorHandler` | ported |
| `SM/matcher.xqy` | Public API; `find-document-matches-*`, options, blocks | `Matcher` (find functions), `options/MatchOptionsService`, `store/BlockStore` | ported; notification functions not migrated |
| `SM/matcher-impl/matcher-impl.xqy` | Compiles options, builds match and boost queries, searches, scores, builds results, results to JSON | `Matcher`, `MatchResults`, `query/*`, `search/*` | ported; ranking and the serialized `match-query` approximated; `lock-on-search` and non-trivial `$filter-query` not migrated |
| `SM/matcher-impl/options-impl.xqy` | Stores options as XML, lists names, XML/JSON conversion | `options/MatchOptionsService`, `options/OptionsCodec`, `options/MatchOptions` | ported |
| `SM/matcher-impl/helper-impl.xqy` | Property name to QName and to value/range query | `options/PropertyHelper` | ported for `property-defs`; Entity Services lookup not migrated |
| `SM/matcher-impl/blocks-impl.xqy` | Match blocks as RDF triples | `store/BlockStore` (table `match_blocks`) | ported |
| `SM/matcher-impl/notification-impl.xqy` | Imported by `matcher.xqy` and `matcher-impl.xqy`; never called by `sm-match` | none | not migrated |
| `SM/algorithms/base.xqy` | Algorithm name to function map, setup hooks | `algorithms/AlgorithmRegistry`, `algorithms/MatchAlgorithm` | ported for built-in algorithms; custom XQuery/JavaScript algorithm modules not migrated |
| `SM/algorithms/double-metaphone.xqy` | Expand a value with similar-sounding dictionary words | `algorithms/DoubleMetaphoneAlgorithm`, `algorithms/SpellSuggest`, `store/DictionaryStore` | approximated |
| `SM/algorithms/thesaurus.xqy` | Expand a value with thesaurus synonyms | `algorithms/ThesaurusAlgorithm` | approximated |
| `SM/algorithms/zip.xqy` | 5-digit vs ZIP+4 matching | `algorithms/ZipAlgorithm` | ported; wildcard handling approximated |
| `SM/algorithms/standard-reduction.xqy` | Subtract weight when all listed properties match | `algorithms/StandardReductionAlgorithm` | ported |
| `SM/constants.xqy` | Collection names, actions, formats, instance scope | constants in `Matcher`, `content/ContentDocument` | ported (only the constants the flow reads) |
| `SM/impl/collections.xqy` | Content collections from the options | `Matcher.contentCollections` | ported |
| `SM/telemetry.xqy` | Usage counter | `store/Telemetry` (table `usage_metrics`) | ported |
| `SM/sm-entity-services.xqy`, `SM/impl/sm-es-impl.xqy` | Resolve `target-entity` property definitions from Entity Services models (SPARQL over model triples) | none | not migrated |
| `SM/function-extension/base.xqy`, `functional.xqy` | Look up and apply algorithm functions by name, module and arity | Spring bean lookup in `AlgorithmRegistry` | replaced |
| `/MarkLogic/json/json.xqy` | Custom XML/JSON transforms | `OptionsCodec`, `MatchResults.toJson` (Jackson) | ported for the options and results shapes |
| `/MarkLogic/spell.xqy` | `spell:suggest`, `spell:make-dictionary` | `SpellSuggest`, `DictionaryStore` | approximated |
| `/MarkLogic/thesaurus.xqy` | `thsr:lookup`, `thsr:expand` | `ThesaurusAlgorithm` | approximated |
| `/MarkLogic/semantics.xqy` | Triples for blocks | SQL in `BlockStore` | ported |

## 2. MarkLogic built-ins per module

Only built-ins with database, index or runtime meaning are listed; plain XPath/XQuery functions (`fn:string`,
`fn:count`, ...) translate one-to-one to Java and are left out. `map:map`, `map:get`, `map:put`, `map:entry`,
`map:new`, `map:contains`, `map:keys` appear in almost every module and become `java.util.Map` or records
everywhere.

### `services/sm-match.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| REST extension contract (`get`/`post`/`put`/`delete`, `$params`, `rs:` parameters) | Request dispatch | Spring MVC mapping on `/v1/resources/sm-match`; parameters read with or without the `rs:` prefix |
| `%rapi:transaction-mode("query")` | Read-only transaction | Read-only code path; the only write is the usage counter |
| `fn:doc($uri)` | Load the source document | `DocumentStore.document` (`SELECT content FROM documents`) |
| `object-node("document")`, `element(matcher:options)` node tests | Read document/options from the body | Jackson tree and DOM checks in `SmMatchController` |
| `fn:error((), "RESTAPI-SRVEXERR", (code, status, message))` | 400 and 405 responses | `RestApiException`, rendered as the REST API `errorResponse` JSON |
| `cts:true-query()` | "No filter" argument | Dropped; the service never filters |
| `document { }` / `matcher:results-to-json` | JSON response | `MatchResults.toJson` |

### `SM/matcher.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `array-node("thresholds")/object-node()`, `*:thresholds/*:threshold/@above` | Lowest threshold from XML or JSON options | `MatchOptions.minimumThreshold` (JSON is converted to XML first) |
| `$options//*:max-scan` | Default page length | `MatchOptions.maxScan` (empty for options supplied as JSON, as the XPath finds nothing in a JSON node) |
| `xdmp:log` | Deprecation notices | Not needed (deprecated variants not exposed) |
| `fn:error(xs:QName("SM-INVALID-FORMAT"), ...)` | Invalid format argument | Typed Java methods (`getOptionsAsXml`, `getOptionsAsJson`) |

### `SM/matcher-impl/matcher-impl.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `cts:search(fn:collection(), $query, ("unfiltered", "score-simple"), 0)[$range]` | Ranked, paged candidates | `SearchIndex.search`: OpenSearch `function_score` query with `from`/`size` |
| `cts:boost-query($match, $boost)` | Match with one query, rank with another | `function_score`: `query` is the match query, each boost query is a weighted `filter` function, `score_mode: sum`, `boost_mode: replace` |
| `cts:score`, score-simple (8 points per term, times 256) | Relevance ordering | Sum of the weights of the boost queries a document satisfies, ties by URI. **Approximated** |
| `xdmp:estimate(cts:search(...))` | `total` attribute | `SearchIndex.count` (OpenSearch `_count`) |
| `cts:and-query`, `cts:or-query`, `cts:and-not-query` | Query composition | `Query.And` / `Or` / `AndNot` to `bool` `filter` / `should` + `minimum_should_match: 1` / `must_not` |
| `cts:collection-query` | Restrict to content collections | `Query.Collection` to `term` on `collections` |
| `cts:document-query` | Exclude the source document and blocked URIs | `Query.Documents` to `terms` on `uri` |
| `cts:element-query(es:instance, ...)`, `cts:json-property-scope-query("instance", ...)` | Only match inside the instance | `leaves.i = true` on every nested leaf query (`scoped` flag) |
| `cts:contains($result, $query)` | Which boost queries a candidate satisfies | `QueryEvaluator.contains` on the document loaded from PostgreSQL |
| `cts:or-query-queries` | Members of the boost query | `List<Query>` |
| `cts:element-walk(document{$queries}, $QUERIES_WITH_WEIGHT, ...)` | Sum `@weight` of every weighted query inside a satisfied boost query | `Query.weights` |
| `cts:walk($result, $query, $cts:node/...)` | Nodes that matched (`includeMatches`) | `QueryEvaluator.walk` |
| `xdmp:path(., fn:true())` | Path of a matched node | Paths built in `ContentDocument` (`fn:doc("uri")/es:envelope/es:instance/...`) |
| `xdmp:node-uri`, `fn:base-uri` | URI of the source and of each result | `ContentDocument.uri`, `uri` field of the hit |
| `xdmp:node-kind`, `object-node()`/`array-node()` tests | Is the source document JSON? | `ContentDocument.isJson` |
| `cts:query($xml)`, `document{$query}`, `xdmp:xslt-eval` (strip weights) | Set every weight to 0 in the match query | `Query.stripWeights` |
| `xdmp:key-from-QName`, `fn:node-name` | Values keyed by QName | `{namespace}localname` strings |
| `sem:uuid-string` | Query ids for a per-request cache | Identity map keyed by the compiled entry |
| `fn:generate-id` + module-level `map:map` caches | Per-request memoisation of compiled options | Options are compiled per call; no cache |
| `xdmp:trace-enabled`, `xdmp:trace`, `xdmp:elapsed-time` | Trace events | Not ported (use the logging framework if needed) |
| `fn:function-lookup(xs:QName("xdmp:lock-for-update"), 1)` | `lock-on-search` | **Not migrated**; `sm-match` always passes `fn:false()` |
| `json:config("custom")`, `json:transform-to-json-object`, `xdmp:to-json` | Results XML to JSON | `MatchResults.toJson` |

### `SM/matcher-impl/options-impl.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `xdmp:document-insert(uri, $options, xdmp:default-permissions(), collections)` | Store options | `INSERT ... ON CONFLICT` into `match_options` (still XML) |
| `fn:doc($ALGORITHM-OPTIONS-DIR || $name || ".xml")` | Read options | `SELECT content FROM match_options WHERE name = ?` |
| `cts:uris('', (), cts:collection-query($MATCH-OPTIONS-COLL))` | List option names | `SELECT name FROM match_options ORDER BY name` |
| `json:config`, `json:transform-from-json`, `json:transform-to-json-object`, `xdmp:to-json`, `object-node {}`, `array-node {}`, `null-node {}` | Options JSON to XML and back, with camel-casing, attribute names and array element names | `OptionsCodec.fromJson` / `toJson` with the same name lists |
| `cts:reference-parse` | Index references to and from JSON/XML | `OptionsCodec.parseReference` (element and JSON property references); other kinds are converted but rejected at match time |
| `xdmp:default-permissions` | Document permissions | None; access control belongs in front of the service |

### `SM/matcher-impl/helper-impl.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `cts:element-value-query($qname, $values, "case-insensitive", $weight)` | Match an element by value | `Query.Value(json=false)`; OpenSearch `nested` query on `leaves` with `term` on name, `terms` on the lower-cased, whitespace-normalized value |
| `cts:json-property-value-query($name, (strings, numbers, booleans), "case-insensitive", $weight)` | Match a JSON property by value | `Query.Value(json=true)`; same, plus numeric (`leaves.num`) and boolean alternatives by node type |
| `cts:range-query($references, "=", $values, (), $weight)` | Match through a range index | `Query.Range`; `terms` on a key chosen from scalar type and collation (`s1`, `lower`, `raw`, `num`). No range index is needed |
| `cts:reference-parse`, `cts:reference-scalar-type` | Reference type | `IndexReference` |
| `cts:element-query`, `cts:json-property-scope-query` (entity scope) | Scope to the entity type from the model | **Not migrated** (Entity Services) |
| `fn:QName`, `xdmp:encode-for-NCName` | Build QNames | `ContentDocument.clark`; NCName encoding only applies to the Entity Services path |
| `fn:generate-id` + `map:map` cache | Memoisation | None needed |

### `SM/matcher-impl/blocks-impl.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `sem:rdf-insert((sem:triple(sem:iri($a), $PRED-MATCH-BLOCK, sem:iri($b)), <reverse>))` | Record a block both ways | Two rows in `match_blocks`, `ON CONFLICT DO NOTHING` |
| `sem:sparql("select distinct(?uri as ?blocked) where { ?uri ?isBlocked ?target }", bindings, "map", cts:or-query(cts:element-value-query(sem:object ...), cts:json-property-value-query("object" ...)))` | URIs blocked for a URI | `SELECT uri1 FROM match_blocks WHERE uri2 = ?` |
| `cts:triples`, `sem:database-nodes`, `xdmp:node-delete` | Remove a block; report whether one existed | `DELETE ... WHERE (uri1, uri2) IN both orders`, row count > 0 |
| `array-node {}` | Return type | `List<String>` |

### `SM/algorithms/base.xqy` and `SM/function-extension/*.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `fn:function-lookup(fn:QName(ns, $name), 3)` | Find a built-in algorithm by name | `AlgorithmRegistry`: Spring beans keyed by `MatchAlgorithm.function()` |
| `xdmp:function(QName, $at)`, `xdmp:apply`, `xdmp:eval`, `xdmp:javascript-eval`, `xdmp:uri-content-type` | Load and call a custom algorithm from a module in the modules database | **Not migrated**; a custom algorithm must be re-implemented as a `MatchAlgorithm` bean with the same `function` name |
| `xdmp:annotation` (`%algorithms:setup`), `xdmp:function-module`, `xdmp:function-name`, `xdmp:function-parameter-name`, `xdmp:from-json` | Discover setup functions and bind arguments by name | `MatchAlgorithm.setup` default method |
| `fn:generate-id` + `map:map` cache | Memoisation | None needed |

### `SM/algorithms/double-metaphone.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `spell:suggest($dictionary, $value, <distance-threshold>)` | Similar-sounding words | `SpellSuggest.suggest`: Apache Commons Codec `DoubleMetaphone` keys plus Levenshtein distance. **Approximated** |
| `spell:make-dictionary(cts:values($reference))` | Build a dictionary from the values of a property | `DictionaryStore.save(uri, DocumentStore.values(name, json))` (tables `dictionaries`, `dictionary_words`, `document_values`) |
| `cts:values`, `cts:element-reference($qname, "collation=...")`, `cts:reference-parse`, `fn:default-collation` | Read a value lexicon (requires a range index) | `SELECT DISTINCT value FROM document_values WHERE name = ?`; no index required |
| `fn:doc-available($dictionary)` | Build only once | `DictionaryStore.exists` |
| `xdmp:spawn-function(..., update-auto-commit)`, `fn:function-lookup(xs:QName("xdmp:document-insert"), 4)` | Write the dictionary from a task-server task | Written synchronously while the options are saved |
| `xdmp:log`, `xdmp:quote` | Log a failed build | Exceptions propagate |

### `SM/algorithms/thesaurus.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `thsr:lookup($thesaurus-uri, fn:lower-case($value))` | Entries for a term | `ThesaurusAlgorithm.lookup`: parse the thesaurus XML document stored under that URI |
| `thsr:expand($query, $entries, $weight, (), $filter)` | Rewrite the query with synonyms | Or-query of the original value query and one query for all synonyms. **Approximated**; `filter` ignored |

### `SM/algorithms/zip.xqy`, `SM/algorithms/standard-reduction.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| Value query with text `12345-*` | Wildcard match of ZIP+4 values | OpenSearch `wildcard` query on the value key, only for the pattern this algorithm builds |
| `cts:and-query` with weights `-abs(weight)`, `0`, ... | Reduction | `Query.And`; the negative weight is applied when scoring in Java, and as a positive function on the complement in OpenSearch |

### `SM/telemetry.xqy`, `SM/constants.xqy`, `SM/impl/collections.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `xdmp:feature-metric-register`, `xdmp:feature-metric-increment`, `xdmp:feature-metric-status`, `xdmp:set` | Usage counter, once per request | `usage_metrics` table upsert, once per `find-document-matches` call |
| `sem:iri("http://marklogic.com/smart-mastering/match-block")` | Block predicate | Implied by the `match_blocks` table |
| Collections (`mdm-content`, `mdm-options`, `mdm-match-options`, `mdm-algorithm`, `mdm-dictionary`) | Grouping documents | `document_collections` rows and the `collections` field for content; dedicated tables for options and dictionaries |

### `SM/sm-entity-services.xqy`, `SM/impl/sm-es-impl.xqy`

| Built-in | Used for | Replacement |
|---|---|---|
| `sem:sparql` over Entity Services model triples, `fn:collection("http://marklogic.com/entity-services/models")`, `xdmp:encode-for-NCName` | Resolve a property through `target-entity` | **Not migrated**. Properties must be declared in `property-defs`. Without `target-entity` an undeclared property is skipped, exactly as when no entity definition is found; with `target-entity` the request is rejected with 400 |

## 3. Data placement

| MarkLogic | PostgreSQL | OpenSearch |
|---|---|---|
| Content documents (XML or JSON) | `documents(uri, format, content)` holds the original text | Index `sm-content`: `uri`, `collections`, and one nested `leaves` entry per scalar node (`n` name, `t` node type, `i` inside instance, `raw`/`lc`/`lower`/`s1`/`num` comparison keys) |
| Collections | `document_collections` | `collections` keyword field |
| Range index / value lexicon | `document_values(uri, name, value)` | not used |
| Match options documents | `match_options(name, content)` | not indexed |
| Match-block triples | `match_blocks(uri1, uri2)` | not indexed |
| Spelling dictionaries | `dictionaries`, `dictionary_words` | not indexed |
| Thesaurus documents | `documents` (thesaurus XML under its URI) | indexed like any document, never in a content collection unless you put it there |
| Feature metrics | `usage_metrics` | not used |
