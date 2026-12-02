# Schema discovery: from schemaless documents to a contract a consumer can trust

A working, tested example of one migration problem: the document store holds XML and JSON with no
declared schema, structured fields sit next to free text, and the same field changes type, shape or
presence from one document to the next. This module shows how that is **understood** (profile),
**decided** (a reviewed decisions file), **pulled out** (PostgreSQL + OpenSearch, with rejects) and
**revealed** to the people who consume the data (API, JSON Schema, data dictionary).

```mermaid
flowchart LR
  subgraph SRC["1. Documents (no schema)"]
    D1["Repository corpus<br/>XML + JSON fixtures and examples"]
    D2["SYNTHETIC corpus<br/>deliberately ambiguous"]
  end
  subgraph PRO["2. Profile"]
    P["Profiler (Java CLI)<br/>per field path: types, presence,<br/>cardinality, formats, examples,<br/>structured / semi / unstructured,<br/>ambiguities with evidence"]
  end
  subgraph DEC["3. Decisions"]
    PD["decisions.proposed.json<br/>(draft, conservative)"]
    RD["decisions.json<br/>(reviewed by a person)"]
  end
  subgraph EXT["4. Extraction"]
    X["Extractor + Loader<br/>lossless conversions only"]
    PG[("PostgreSQL<br/>typed columns + JSONB<br/>original bytes<br/>rejects with reason")]
    OS[("OpenSearch<br/>free text, full-text index")]
  end
  subgraph CON["5. Consumer contract"]
    API["Spring Boot API<br/>filter + full-text in one call"]
    C["OpenAPI document<br/>JSON Schema per entity<br/>data dictionary"]
  end
  D1 --> P
  D2 --> P
  P --> PD --> RD
  P -- "profile.json" --> C
  RD --> X
  D1 --> X
  D2 --> X
  X -- "fits" --> PG
  X -- "free text" --> OS
  X -- "does not fit" --> PG
  RD --> C
  PG --> API
  OS --> API
  C --> API
```

The rule that runs through all five steps: **nothing is guessed and nothing is dropped.** The profiler
only observes. A value becomes a typed column only when the conversion is lossless. A document that
does not fit the decisions goes to a rejects table with the reason. Every document, loaded or
rejected, is kept byte for byte.

Everything between `BEGIN` and `END` markers in this file is copied from the files under [`out/`](out)
by [`scripts/embed-readme.py`](scripts/embed-readme.py); those files were written by the runs described
under [How to run it](#how-to-run-it). Nothing in those blocks was typed by hand.

## The two corpora

| Corpus | What it is | Where |
|---|---|---|
| `repo` | This repository's own documents, read in place and not edited: the unit-test fixtures under `src/test/ml-modules/root/test/suites/*/test-data` and the example data under `examples/`. Selected by the globs in [`corpora/repo/corpus.json`](corpora/repo/corpus.json). | repository root |
| `synthetic` | **SYNTHETIC.** Invented equipment-incident reports with deliberate ambiguity and free text. Written by [`SyntheticCorpusGenerator`](src/main/java/schemadiscovery/synthetic/SyntheticCorpusGenerator.java) with no randomness, so document number *i* fully determines its content. Every document carries a `synthetic` marker. No real data. | [`corpora/synthetic/documents`](corpora/synthetic/documents) |

The repository's documents are fairly regular, which is why the synthetic corpus exists: it exercises
mixed date formats, numbers stored as text, names in three shapes, scalar-or-array fields, XML mixed
content, narrative notes, and documents that cannot be parsed at all.

<!-- BEGIN:corpus-summary -->
| Corpus | Collection | Documents read | Profiled as records | Not profiled | Leaf fields: structured / semi-structured / unstructured | Fields with a WARN ambiguity |
|---|---|---:|---:|---:|---|---:|
| repo | `person` | 82 | 59 | 23 | 18 / 33 / 0 | 32 |
| repo | `organization` | 40 | 40 | 0 | 7 / 2 / 3 | 0 |
| synthetic (SYNTHETIC) | `incident` | 52 | 49 | 3 | 6 / 24 / 4 | 28 |
<!-- END:corpus-summary -->

## 1. Profile: what is actually in the documents

```bash
java -jar target/schema-discovery-0.1.0.jar profile --corpus corpora/synthetic/corpus.json --out out/synthetic
```

writes `profile.json` (complete, machine-readable), `profile.md` (below) and `decisions.proposed.json`.

How to read it:

- **Field path**: relative to the record root when it has no leading `/`; `@name` is an XML attribute,
  `#text` the text of an element that also has attributes. XML namespaces are ignored for the path
  and reported separately.
- **Observed types**: `integer`, `decimal`, `boolean` are native JSON types. `string(integer)`,
  `string(date)` and so on are strings whose content looks like that type; all XML text is in this
  group because XML carries no types. `text` is a string of six words or more, `mixed` is XML text
  interleaved with child elements.
- **Presence**: records that have the path, out of the records profiled. **Card.** is values per record.
- **Class**: `structured` = one scalar type, one value per record, nothing that needs a decision;
  `unstructured` = at least half of the values are free text or mixed content; `semi-structured` =
  everything else (conflicting types or shapes, repeating values, never valued).
- **Ambiguities**: bold codes are WARN (a decision is needed before the field can be typed), the rest
  are INFO.

| Code | Meaning |
|---|---|
| `TYPE_CONFLICT` | more than one logical type or shape at the same path |
| `REPRESENTATION_CONFLICT` | JSON writes the same type both natively and as a quoted string |
| `XML_VS_JSON` | the path exists in one format only, or the two formats carry different types |
| `SCALAR_VS_ARRAY`, `MULTI_VALUED` | one value in some records, several in others |
| `MIXED_CONTENT` | XML text interleaved with child elements |
| `DATE_FORMAT_CONFLICT`, `DAY_MONTH_ORDER` | several date formats; slash dates that are valid as month/day and as day/month |
| `DIGITS_OR_DATE` | eight digits that are also a valid `yyyyMMdd` date |
| `NEVER_VALUED`, `NULLABLE`, `OPTIONAL` | always empty; sometimes null or empty; absent in some records |
| `ROOT_SPECIFIC` | the field only exists under one of several record roots (a hint that another root names it differently) |
| `NAMESPACE_VARIANT`, `CASE_VARIANTS` | same element in several XML namespaces; values that differ only by letter case |

### Profiler output, SYNTHETIC corpus

<!-- BEGIN:profile-synthetic -->
### Profile of corpus `synthetic` (SYNTHETIC)

SYNTHETIC. Invented equipment-incident reports written by SyntheticCorpusGenerator with deliberate ambiguity: mixed date formats, numbers stored as text, names in three shapes, scalar-or-array fields, XML mixed content and free-text narrative. No real data.

#### Collection `incident`

- Documents read: 52 {JSON=26, XML=26}
- Documents whose bytes repeat an earlier document: 0
- Records profiled: 49 {JSON=25, XML=24}
- Documents not profiled: 3
- Record roots: `/incident`
- Leaf fields by classification: {structured=6, semi-structured=24, unstructured=4}
- Ambiguities by code: {CASE_VARIANTS=1, DATE_FORMAT_CONFLICT=1, DAY_MONTH_ORDER=1, MIXED_CONTENT=1, MULTI_VALUED=5, NULLABLE=1, OPTIONAL=37, REPRESENTATION_CONFLICT=1, SCALAR_VS_ARRAY=3, TYPE_CONFLICT=8, XML_VS_JSON=27}

##### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/incident` | JSON | 25 | `documents/incident-0001.json` |
| `/incident` | XML | 24 | `documents/incident-0002.xml` |
| `/memo` | XML | 1 | `documents/incident-9003-wrong-root.xml` |

##### Documents not profiled

| Document | Reason | Detail |
|---|---|---|
| `documents/incident-9001-malformed.xml` | PARSE_ERROR | XML: line 5: The element type "narrative" must be terminated by the matching end-tag "</narrative>". |
| `documents/incident-9002-truncated.json` | PARSE_ERROR | JSON: Unexpected end-of-input in VALUE_STRING |
| `documents/incident-9003-wrong-root.xml` | NO_RECORD_ROOT | none of [/incident] exists; document starts with /memo |

##### Fields

Paths without a leading `/` are relative to the record root; paths with one are outside it. Containers (paths that only hold nested objects) are omitted here and kept in the JSON report.

| Field path | Class | Observed types | Presence | Card. | Distinct | Formats | Examples | Ambiguities |
|---|---|---|---:|---|---:|---|---|---|
| `synthetic` | semi-structured | boolean x25 | 25/49 (51.0%) | 0..1 | 1 |  | true | **XML_VS_JSON**, OPTIONAL |
| `id` | semi-structured | string x24 | 24/49 (49.0%) | 0..1 | 24 | A(3)-9(4) x24 | INC-0001; INC-0003; INC-0005 | **XML_VS_JSON**, OPTIONAL |
| `status` | structured | string x49 | 49/49 (100.0%) | 1 | 5 | A(6) x24, A(4) x17, A(2)-A(8) x8 | closed; open; Open | CASE_VARIANTS |
| `severity` | semi-structured | string(integer) x34, integer x13, string x2 | 48/49 (98.0%) | 0..n | 7 | 9 x34, A(4) x1, A(3) x1 | 2; 3; 4 | **TYPE_CONFLICT**, **SCALAR_VS_ARRAY**, **MULTI_VALUED**, **REPRESENTATION_CONFLICT**, XML_VS_JSON, OPTIONAL |
| `reportedDate` | semi-structured | string(date) x42, string x1 | 43/49 (87.8%) | 0..1 | 43 | yyyy-MM-dd x18, slash x12, yyyyMMdd x6, d MMM yyyy x6, A(7) x1 | 2024-01-04; 20240107; 10 Jan 2024 | **TYPE_CONFLICT**, **DATE_FORMAT_CONFLICT**, **DAY_MONTH_ORDER**, **XML_VS_JSON**, OPTIONAL |
| `closedDate` | structured | string(date) x24 | 24/49 (49.0%) | 0..1 | 24 | yyyy-MM-dd x24 | 2024-01-06; 2024-01-15; 2024-01-18 | OPTIONAL |
| `site` | semi-structured | object x32, string x16 | 48/49 (98.0%) | 0..1 | 1 | A-9(2) x16 | S-02 | **TYPE_CONFLICT**, OPTIONAL |
| `reporter` | semi-structured | string x24, object x24 | 48/49 (98.0%) | 0..1 | 19 | 15 different shapes | Example, Jordan; Riley Example; Casey Example | **TYPE_CONFLICT**, OPTIONAL |
| `tags` | semi-structured | string x22 | 16/49 (32.7%) | 0..n | 4 | A(10) x11, A(9) x6, A(6) x5 | safety; mechanical; electrical | **SCALAR_VS_ARRAY**, **MULTI_VALUED**, **XML_VS_JSON**, OPTIONAL |
| `estimatedCost` | semi-structured | string x20, null x5, decimal x5, empty x5, string(decimal) x4 | 39/49 (79.6%) | 0..1 | 29 | 9,9(3).9(2) x10, A(3)_9(3) x6, 9(4).9 x4, A(3)_9(4) x4 | 1,201.00; USD 720; 1025.5 | **TYPE_CONFLICT**, XML_VS_JSON, OPTIONAL, NULLABLE |
| `narrative` | unstructured | text x30, mixed x11, string x7 | 48/49 (98.0%) | 0..1 | 14 | A(3)_A(8)_A(4). x7 | During the morning round the operator noticed that pump 4 was leaking....; During the morning round the operator noticed that valve 12 was overhe...; See attached form. | **MIXED_CONTENT**, **XML_VS_JSON**, OPTIONAL |
| `notes` | unstructured | text x24 | 16/49 (32.7%) | 0..n | 11 |  | Spare part ordered, expected within 2 working days.; Follow-up: replaced the seal and tested under load for 13 minutes.; Supervisor asked for a second inspection before restart. | **SCALAR_VS_ARRAY**, **MULTI_VALUED**, **XML_VS_JSON**, OPTIONAL |
| `details/asset/type` | structured | string x24 | 24/49 (49.0%) | 0..1 | 3 | A(4) x8, A(8) x8, A(6) x8 | pump; conveyor; boiler | OPTIONAL |
| `details/readings/t` | semi-structured | string x24 | 12/49 (24.5%) | 0..n | 2 | 9(2):9(2) x24 | 08:00; 09:00 | **XML_VS_JSON**, OPTIONAL |
| `details/readings/psi` | semi-structured | decimal x12, string x12 | 12/49 (24.5%) | 0..n | 8 | A/A x12 | 31.5; n/a; 35.5 | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |
| `@id` | semi-structured | string x23 | 23/49 (46.9%) | 0..1 | 23 | A(3)-9(4) x23 | INC-0002; INC-0004; INC-0006 | **XML_VS_JSON**, OPTIONAL |
| `@synthetic` | semi-structured | string(boolean) x24 | 24/49 (49.0%) | 0..1 | 1 | A(4) x24 | true | **XML_VS_JSON**, OPTIONAL |
| `site/@code` | semi-structured | string x16 | 16/49 (32.7%) | 0..1 | 2 | A-9(2) x16 | S-03; S-01 | **XML_VS_JSON**, OPTIONAL |
| `site/#text` | semi-structured | string x16 | 16/49 (32.7%) | 0..1 | 2 | A(5) x8, A(5)_A(5) x8 | Depot; North Plant | **XML_VS_JSON**, OPTIONAL |
| `details/shift` | structured | string x12 | 12/49 (24.5%) | 0..1 | 2 | A(3) x6, A(5) x6 | day; night | OPTIONAL |
| `details/checklist/lockout` | semi-structured | string x6, boolean x6 | 12/49 (24.5%) | 0..1 | 2 | A(3) x6 | yes; true | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |
| `site/code` | semi-structured | string x16 | 16/49 (32.7%) | 0..1 | 2 | A-9(2) x16 | S-01; S-03 | **XML_VS_JSON**, OPTIONAL |
| `site/name` | semi-structured | string x16 | 16/49 (32.7%) | 0..1 | 2 | A(5)_A(5) x8, A(5) x8 | North Plant; Depot | **XML_VS_JSON**, OPTIONAL |
| `details/checklist/permit` | semi-structured | string x6 | 6/49 (12.2%) | 0..1 | 6 | A-9(3) x6 | P-103; P-111; P-119 | **XML_VS_JSON**, OPTIONAL |
| `reporter/given` | structured | string x24 | 24/49 (49.0%) | 0..1 | 5 | A(5) x14, A(6) x10 | Morgan; Avery; Jordan | OPTIONAL |
| `reporter/family` | structured | string x24 | 24/49 (49.0%) | 0..1 | 5 | A(11) x7, A(4) x7, A(6) x5, A(7) x3, A(8) x2 | Example; Sample; Placeholder | OPTIONAL |
| `tag` | semi-structured | string x24 | 16/49 (32.7%) | 0..n | 4 | A(10) x12, A(9) x6, A(6) x6 | electrical; recurring; safety | **MULTI_VALUED**, **XML_VS_JSON**, OPTIONAL |
| `narrative/equipment` | semi-structured | string x11 | 11/49 (22.5%) | 0..1 | 3 | A(8)_A x4, A(6)_9 x4, A(4)_9 x3 | conveyor B; boiler 1; pump 4 | **XML_VS_JSON**, OPTIONAL |
| `narrative/symptom` | semi-structured | string x11 | 11/49 (22.5%) | 0..1 | 2 | A(9) x6, A(7) x5 | vibrating; leaking | **XML_VS_JSON**, OPTIONAL |
| `narrative/emphasis` | semi-structured | string x11 | 11/49 (22.5%) | 0..1 | 1 | A(2)_A(8) x11 | No injuries | **XML_VS_JSON**, OPTIONAL |
| `note` | unstructured | text x16, object x8 | 16/49 (32.7%) | 0..n | 3 |  | Spare part ordered, expected within 1 working days.; Supervisor asked for a second inspection before restart.; Spare part ordered, expected within 3 working days. | **TYPE_CONFLICT**, **MULTI_VALUED**, **XML_VS_JSON**, OPTIONAL |
| `details/asset/serial` | semi-structured | string x12 | 12/49 (24.5%) | 0..1 | 12 | A(2)-9(4) x12 | SN-1004; SN-1008; SN-1012 | **XML_VS_JSON**, OPTIONAL |
| `note/@author` | semi-structured | string x8 | 8/49 (16.3%) | 0..1 | 8 | 7 different shapes | Riley Sample; Casey Placeholder; Morgan Testcase | **XML_VS_JSON**, OPTIONAL |
| `note/#text` | unstructured | text x8 | 8/49 (16.3%) | 0..1 | 8 |  | Follow-up: replaced the seal and tested under load for 16 minutes.; Follow-up: replaced the seal and tested under load for 22 minutes.; Follow-up: replaced the seal and tested under load for 28 minutes. | **XML_VS_JSON**, OPTIONAL |

##### Ambiguities with evidence

WARN means a decision is needed before the field can be typed; INFO is worth knowing. Every WARN is listed, and every INFO that has evidence; OPTIONAL, ROOT_SPECIFIC and NAMESPACE_VARIANT are in the Fields table (and in full in profile.json). A path that exists in only one format is listed once, at its topmost element.

| Field path | Code | Severity | What was observed | Evidence (document: value) |
|---|---|---|---|---|
| `synthetic` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 25/25, XML 0/24) | `documents/incident-0001.json`: true |
| `id` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 24/25, XML 0/24) | `documents/incident-0001.json`: "INC-0001" |
| `severity` | TYPE_CONFLICT | WARN | observed integer x47, string x2 | `documents/incident-0001.json`: 2<br>`documents/incident-0005.json`: "high" |
| `severity` | SCALAR_VS_ARRAY | WARN | JSON array in 1 documents, single value in 24 | `documents/incident-9004-severity-list.json`: array of 2<br>`documents/incident-0001.json`: 2 |
| `severity` | MULTI_VALUED | WARN | more than one value in 1 of the 48 records that have it, exactly one in the rest | `documents/incident-9004-severity-list.json`: more than one value |
| `severity` | REPRESENTATION_CONFLICT | WARN | JSON writes integer natively 13 times and as a quoted string 12 times | `documents/incident-0001.json`: 2<br>`documents/incident-0003.json`: "4" |
| `reportedDate` | TYPE_CONFLICT | WARN | observed date x42, string x1 | `documents/incident-0001.json`: "2024-01-04"<br>`documents/incident-0022.xml`: "unknown" |
| `reportedDate` | DATE_FORMAT_CONFLICT | WARN | date formats {yyyy-MM-dd=18, yyyyMMdd=6, d MMM yyyy=6, slash=12} | `documents/incident-0001.json`: 2024-01-04<br>`documents/incident-0002.xml`: 20240107<br>`documents/incident-0003.json`: 10 Jan 2024<br>`documents/incident-0004.xml`: 01/13/2024 |
| `reportedDate` | DAY_MONTH_ORDER | WARN | slash dates: 3 only valid month-first, 4 only valid day-first, 5 valid either way | `documents/incident-0004.xml`: 01/13/2024<br>`documents/incident-0005.json`: 16/01/2024<br>`documents/incident-0012.xml`: 02/06/2024 |
| `reportedDate` | XML_VS_JSON | WARN | JSON carries [date], XML carries [date, string] | `documents/incident-0001.json`: "2024-01-04"<br>`documents/incident-0002.xml`: "20240107" |
| `site` | TYPE_CONFLICT | WARN | observed string x16, object x32 | `documents/incident-0002.xml`: {object: @code, #text}<br>`documents/incident-0001.json`: "S-02" |
| `reporter` | TYPE_CONFLICT | WARN | observed string x24, object x24 | `documents/incident-0004.xml`: {object: given, family}<br>`documents/incident-0001.json`: "Example, Jordan" |
| `tags` | SCALAR_VS_ARRAY | WARN | JSON array in 8 documents, single value in 8 | `documents/incident-0003.json`: array of 2<br>`documents/incident-0001.json`: "safety" |
| `tags` | MULTI_VALUED | WARN | more than one value in 7 of the 16 records that have it, exactly one in the rest | `documents/incident-0003.json`: more than one value |
| `tags` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 16/25, XML 0/24) | `documents/incident-0001.json`: "safety" |
| `estimatedCost` | TYPE_CONFLICT | WARN | observed string x20, decimal x9 | `documents/incident-0005.json`: 1025.5<br>`documents/incident-0001.json`: "1,201.00" |
| `narrative` | MIXED_CONTENT | WARN | 11 of 48 occurrences interleave text with child elements | `documents/incident-0004.xml`: mixed: "During the morning round the operator noticed that conveyor B was vibr..." |
| `narrative` | XML_VS_JSON | WARN | JSON carries [text], XML carries [mixed, text] | `documents/incident-0001.json`: "During the morning round the operator noticed that pump 4 was leaking...."<br>`documents/incident-0002.xml`: "During the morning round the operator noticed that valve 12 was overhe..." |
| `notes` | SCALAR_VS_ARRAY | WARN | JSON array in 8 documents, single value in 8 | `documents/incident-0003.json`: array of 2<br>`documents/incident-0001.json`: "Spare part ordered, expected within 2 working days." |
| `notes` | MULTI_VALUED | WARN | more than one value in 8 of the 16 records that have it, exactly one in the rest | `documents/incident-0003.json`: more than one value |
| `notes` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 16/25, XML 0/24) | `documents/incident-0001.json`: "Spare part ordered, expected within 2 working days." |
| `details/readings` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 12/25, XML 0/24) | `documents/incident-0001.json`: {object: t, psi} |
| `details/readings/psi` | TYPE_CONFLICT | WARN | observed decimal x12, string x12 | `documents/incident-0001.json`: 31.5<br>`documents/incident-0001.json`: "n/a" |
| `@id` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 23/24) | `documents/incident-0002.xml`: "INC-0002" |
| `@synthetic` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 24/24) | `documents/incident-0002.xml`: "true" |
| `site/@code` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 16/24) | `documents/incident-0002.xml`: "S-03" |
| `site/#text` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 16/24) | `documents/incident-0002.xml`: "Depot" |
| `details/checklist/lockout` | TYPE_CONFLICT | WARN | observed string x6, boolean x6 | `documents/incident-0003.json`: true<br>`documents/incident-0002.xml`: "yes" |
| `details/checklist/lockout` | XML_VS_JSON | WARN | JSON carries [boolean], XML carries [string] | `documents/incident-0002.xml`: "yes"<br>`documents/incident-0003.json`: true |
| `site/code` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 16/25, XML 0/24) | `documents/incident-0003.json`: "S-01" |
| `site/name` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 16/25, XML 0/24) | `documents/incident-0003.json`: "North Plant" |
| `details/checklist/permit` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 6/25, XML 0/24) | `documents/incident-0003.json`: "P-103" |
| `tag` | MULTI_VALUED | WARN | more than one value in 8 of the 16 records that have it, exactly one in the rest | `documents/incident-0006.xml`: more than one value |
| `tag` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 16/24) | `documents/incident-0004.xml`: "electrical" |
| `narrative/equipment` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 11/24) | `documents/incident-0004.xml`: "conveyor B" |
| `narrative/symptom` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 11/24) | `documents/incident-0004.xml`: "vibrating" |
| `narrative/emphasis` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 11/24) | `documents/incident-0004.xml`: "No injuries" |
| `note` | TYPE_CONFLICT | WARN | observed text x16, object x8 | `documents/incident-0006.xml`: {object: @author, #text}<br>`documents/incident-0004.xml`: "Spare part ordered, expected within 1 working days." |
| `note` | MULTI_VALUED | WARN | more than one value in 8 of the 16 records that have it, exactly one in the rest | `documents/incident-0006.xml`: more than one value |
| `note` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 16/24) | `documents/incident-0004.xml`: "Spare part ordered, expected within 1 working days." |
| `details/asset/serial` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/25, XML 12/24) | `documents/incident-0004.xml`: "SN-1004" |
| `severity` | XML_VS_JSON | INFO | JSON declares [integer] natively; XML carries the same values as untyped text | `documents/incident-0001.json`: 2<br>`documents/incident-0002.xml`: "3" |
| `estimatedCost` | XML_VS_JSON | INFO | JSON declares [decimal] natively; XML carries the same values as untyped text | `documents/incident-0001.json`: "1,201.00"<br>`documents/incident-0002.xml`: "USD 720" |
| `estimatedCost` | NULLABLE | INFO | JSON null 5 times, empty element or empty string 5 times | `documents/incident-0003.json`: null<br>`documents/incident-0008.xml`: (empty) |
<!-- END:profile-synthetic -->

### Profiler output, repository corpus

<details>
<summary>Full profiler output for the repository corpus (collections <code>person</code> and <code>organization</code>)</summary>

<!-- BEGIN:profile-repo -->
### Profile of corpus `repo`

The repository's own sample and test documents (not synthetic, not edited): the MarkLogic unit-test fixtures under src/test and the example data under examples/.

#### Collection `person`

- Documents read: 82 {JSON=26, XML=56}
- Documents whose bytes repeat an earlier document: 21
- Records profiled: 59 {JSON=13, XML=46}
- Documents not profiled: 23
- Record roots: `/envelope/instance/MDM/Person/PersonType`, `/MDM/Person/PersonType`
- Leaf fields by classification: {structured=18, semi-structured=33, unstructured=0}
- Ambiguities by code: {DIGITS_OR_DATE=2, MULTI_VALUED=7, NAMESPACE_VARIANT=29, NEVER_VALUED=3, NULLABLE=3, OPTIONAL=81, ROOT_SPECIFIC=4, TYPE_CONFLICT=7, XML_VS_JSON=40}

##### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/MDM` | XML | 14 | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml` |
| `/envelope` | XML | 41 | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml` |
| `/envelope` | JSON | 24 | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json` |
| `(empty)` | JSON | 2 | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/no-match.json` |
| `/blah` | XML | 1 | `src/test/ml-modules/root/test/suites/matching/test-data/no-match.xml` |

##### Documents not profiled

| Document | Reason | Detail |
|---|---|---|
| `src/test/ml-modules/root/test/suites/customizing-collections/test-data/no-match.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with (empty) |
| `src/test/ml-modules/root/test/suites/match-and-merge/test-data/cross-match-merge-doc-1.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/match-and-merge/test-data/cross-match-merge-doc-2.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/match-and-merge/test-data/cross-match-merge-doc-3.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/match-and-merge/test-data/cross-match-merge-doc-4.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/match-and-merge/test-data/doc4.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/matching-json/test-data/no-match.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with (empty) |
| `src/test/ml-modules/root/test/suites/matching/test-data/no-match.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /blah |
| `src/test/ml-modules/root/test/suites/merging-json/test-data/nested1.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/merging-json/test-data/nested2.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/merging-xml-non-person/test-data/doc1.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/merging-xml-non-person/test-data/doc2.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/merging-xml/test-data/nested1.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/merging-xml/test-data/nested2.xml` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc1.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc2.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc3.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc4.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc5.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc6.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/sorting/test-data/doc7.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/target-entity/test-data/doc1.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |
| `src/test/ml-modules/root/test/suites/target-entity/test-data/doc2.json` | NO_RECORD_ROOT | none of [/envelope/instance/MDM/Person/PersonType, /MDM/Person/PersonType] exists; document starts with /envelope |

##### Fields

Paths without a leading `/` are relative to the record root; paths with one are outside it. Containers (paths that only hold nested objects) are omitted here and kept in the JSON report.

| Field path | Class | Observed types | Presence | Card. | Distinct | Formats | Examples | Ambiguities |
|---|---|---|---:|---|---:|---|---|---|
| `PersonName/PersonNameType/PersonSurName` | structured | string x57 | 57/59 (96.6%) | 0..1 | 8 | A(5) x47, A(7) x8, A(8) x2 | JONES; SWINDLEY; DEMODEC | OPTIONAL, NAMESPACE_VARIANT |
| `PersonName/PersonNameType/PersonGivenName` | structured | string x57 | 57/59 (96.6%) | 0..1 | 12 | A(7) x42, A(4) x5, A(6) x4, A(5) x4, A(8) x2 | LINDSEY; MURIAL; JILL | OPTIONAL, NAMESPACE_VARIANT |
| `Address/AddressType/LocationState` | semi-structured | string x57 | 55/59 (93.2%) | 0..n | 7 | A(2) x57 | OH; TX; MD | **MULTI_VALUED**, OPTIONAL, NAMESPACE_VARIANT |
| `Address/AddressType/AddressPrivateMailboxText` | structured | string(integer) x53 | 53/59 (89.8%) | 0..1 | 7 | 9(2) x25, 9(5) x16, 9(4) x8, 9 x2, 9(3) x2 | 72980; 9; 9999 | OPTIONAL, NAMESPACE_VARIANT |
| `Address/AddressType/AddressSecondaryUnitText` | structured | string x53 | 53/59 (89.8%) | 0..1 | 7 | A(4) x25, A(11) x16, A(8) x10, A(7) x2 | LONDONDERRY; DAYSTAR; VIRGINIA | OPTIONAL, NAMESPACE_VARIANT |
| `Address/AddressType/LocationPostalCode` | semi-structured | string(integer) x52, string x1 | 53/59 (89.8%) | 0..1 | 7 | 9(5) x47, 9(9) x6 | 45505; 75605; 215020000 | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL, NAMESPACE_VARIANT |
| `Address/AddressType/LocationCityName` | structured | string x53 | 53/59 (89.8%) | 0..1 | 7 | A(8) x29, A(11) x16, A(10) x6, A(7) x2 | SPRINGFIELD; LONGVIEW; CUMBERLAND | OPTIONAL, NAMESPACE_VARIANT |
| `IncidentCategoryCodeDate` | semi-structured | empty x36, null x11 | 47/59 (79.7%) | 0..1 | 0 |  |  | OPTIONAL, **NEVER_VALUED**, NAMESPACE_VARIANT |
| `id` | structured | string(integer) x53 | 53/59 (89.8%) | 0..1 | 10 | 9(10) x46, 9(3) x6, 9(9) x1 | 6986792174; 9990936285; 199 | OPTIONAL, NAMESPACE_VARIANT |
| `PersonBirthDate` | structured | string(date) x47 | 47/59 (79.7%) | 0..1 | 5 | yyyyMMdd x47 | 19801001; 20170305; 20170910 | DIGITS_OR_DATE, OPTIONAL, NAMESPACE_VARIANT |
| `PersonSex` | structured | string x25 | 25/59 (42.4%) | 0..1 | 2 | A x25 | F; M | OPTIONAL, NAMESPACE_VARIANT |
| `CaseAmount` | structured | string(decimal) x36, decimal x11 | 47/59 (79.7%) | 0..1 | 6 | 9(4).9 x27, 9(4).9(2) x9 | 4364.83; 2579.87; 1287.9 | XML_VS_JSON, OPTIONAL, NAMESPACE_VARIANT |
| `PersonSSNIdentification/PersonSSNIdentificationType/IdentificationID` | semi-structured | string(integer) x52, string x1 | 53/59 (89.8%) | 0..1 | 7 | 9(9) x47, 9(8) x6 | 393225353; 836706187; 73777777 | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL, NAMESPACE_VARIANT |
| `Revenues/RevenuesType/Revenue` | structured | string(integer) x22, empty x19, string(decimal) x4, null x2 | 47/59 (79.7%) | 0..1 | 3 | 9(4) x22, 9(5).9(2) x4 | 15870.02; 56193.84; 4332 | OPTIONAL, NULLABLE, NAMESPACE_VARIANT |
| `CaseStartDate` | structured | string(date) x47 | 47/59 (79.7%) | 0..1 | 5 | yyyyMMdd x47 | 20110406; 20170626; 20150901 | DIGITS_OR_DATE, OPTIONAL, NAMESPACE_VARIANT |
| `/envelope/headers/id` | semi-structured | string x78 | 43/59 (72.9%) | 0..n | 10 | 10 different shapes | bbc806e4-ff00-4585-9d46-877edbc3248e; 66cbe731-7b56-4c91-9257-18a973008277; 87c2f600-7488-429a-862c-0b2a5f6c6e1e | **MULTI_VALUED**, OPTIONAL |
| `/envelope/headers/sources/source/name` | semi-structured | string x32 | 32/59 (54.2%) | 0..1 | 6 | A(6)9 x30, A(3) x1, A(6) x1 | SOURCE1; SOURCE2; SOURCE4 | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/source/import-id` | semi-structured | string x28, empty x2 | 30/59 (50.8%) | 0..1 | 6 | 4 different shapes | mdm-import-8cf89514-fb1d-45f1-b95f-8b69f3126f04; mdm-import-b96735af-f7c3-4f95-9ea1-f884bc395e0f; mdm-import-81b59b94-10e5-4034-8ccc-df7af5ddac01 | **XML_VS_JSON**, OPTIONAL, NULLABLE |
| `/envelope/headers/sources/source/user` | semi-structured | string x30 | 30/59 (50.8%) | 0..1 | 1 | A(5) x30 | admin | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/source/dateTime` | semi-structured | string(dateTime) x30 | 30/59 (50.8%) | 0..1 | 6 | ISO-8601 offset x30 | 2018-04-26T16:40:02.1386Z; 2018-04-26T16:40:16.760311Z; 2018-05-17T14:52:21.004498Z | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples` | semi-structured | empty x29, object x3 | 38/59 (64.4%) | 0..1 | 0 |  |  | OPTIONAL, NULLABLE |
| `/envelope/attachments` | semi-structured | empty x32 | 45/59 (76.3%) | 0..1 | 0 |  |  | OPTIONAL, **NEVER_VALUED** |
| `Blank` | semi-structured | empty x1 | 1/59 (1.7%) | 0..1 | 0 |  |  | **XML_VS_JSON**, ROOT_SPECIFIC, OPTIONAL, **NEVER_VALUED** |
| `CustomThing` | structured | string(integer) x33 | 33/59 (55.9%) | 0..1 | 3 | 9 x33 | 1; 2; 3 | ROOT_SPECIFIC, OPTIONAL, NAMESPACE_VARIANT |
| `ArrayOfVariousThings` | semi-structured | string x5, integer x2, boolean x2 | 5/59 (8.5%) | 0..n | 3 | A(6) x5 | string; 42; true | **TYPE_CONFLICT**, **MULTI_VALUED**, **XML_VS_JSON**, ROOT_SPECIFIC, OPTIONAL |
| `/envelope/headers/sources/name` | semi-structured | string x11 | 11/59 (18.6%) | 0..1 | 3 | A(6)9 x11 | SOURCE1; SOURCE2; SOURCE3 | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/import-id` | semi-structured | string x11 | 11/59 (18.6%) | 0..1 | 3 | 2 different shapes | mdm-import-8cf89514-fb1d-45f1-b95f-8b69f3126f04; mdm-import-b96735af-f7c3-4f95-9ea1-f884bc395e0f; mdm-import-a96735af-f7c3-4f95-9ea1-f884bc395e0f | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/user` | semi-structured | string x11 | 11/59 (18.6%) | 0..1 | 1 | A(5) x11 | admin | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/dateTime` | semi-structured | string(dateTime) x11 | 11/59 (18.6%) | 0..1 | 3 | ISO-8601 offset x11 | 2018-04-26T16:40:02.1386Z; 2018-04-26T16:40:16.760311Z; 2018-04-26T16:55:00.760311Z | **XML_VS_JSON**, OPTIONAL |
| `/envelope/instance/info/title` | structured | string x17 | 17/59 (28.8%) | 0..1 | 2 | A(3) x10, A(7) x7 | Example; MDM | OPTIONAL |
| `/envelope/instance/info/version` | structured | string x17 | 17/59 (28.8%) | 0..1 | 1 | 9.9.9 x17 | 1.0.0 | OPTIONAL |
| `OnlyOne` | semi-structured | string(integer) x5 | 5/59 (8.5%) | 0..1 | 3 | 9 x5 | 1; 2; 3 | **XML_VS_JSON**, ROOT_SPECIFIC, OPTIONAL |
| `/envelope/headers/meta/PersonSurName` | structured | string x3 | 3/59 (5.1%) | 0..1 | 1 | A(5) x3 | JONES | OPTIONAL, NAMESPACE_VARIANT |
| `/envelope/headers/unconfigured` | structured | string x6 | 6/59 (10.2%) | 0..1 | 3 | A(12)_A(5)_9A x6 | unconfigured value 1a; unconfigured value 2a; unconfigured value 3a | OPTIONAL |
| `/envelope/headers/shallow` | structured | string x6 | 6/59 (10.2%) | 0..1 | 3 | A(7)_A(5)_9 x6 | shallow value 1; shallow value 2; shallow value 3 | OPTIONAL |
| `/envelope/headers/custom/this/has/a/deep/path` | semi-structured | string x3 | 3/59 (5.1%) | 0..1 | 3 | A(4)_A(5)_9 x3 | deep value 1; deep value 2; deep value 3 | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/custom/unconfigured` | structured | string x6 | 6/59 (10.2%) | 0..1 | 3 | A(12)_A(5)_9A x6 | unconfigured value 1b; unconfigured value 2b; unconfigured value 3b | OPTIONAL |
| `/envelope/triple/subject` | semi-structured | string x9 | 3/59 (5.1%) | 0..n | 3 | 3 different shapes | http://marklogic.com/sm-core/lindsey-jones; http://marklogic.com/sm-core/springfield; http://marklogic.com/sm-core/scranton | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triple/predicate` | semi-structured | string x9 | 3/59 (5.1%) | 0..n | 3 | 3 different shapes | http://marklogic.com/sm-core/lives-in; http://marklogic.com/sm-core/ssn; http://marklogic.com/sm-core/is-in | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triple/object` | semi-structured | object x6, string x3 | 3/59 (5.1%) | 0..n | 2 | 2 different shapes | http://dbpedia.org/resource/Springfield,_Ohio; http://dbpedia.org/resource/Scranton,_Pennsylvania | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |
| `/envelope/triple/object/value` | semi-structured | string(integer) x3, string x3 | 3/59 (5.1%) | 0..n | 3 | 9(9) x3, A(12) x2, A(4) x1 | 393225353; Ohio; Pennsylvania | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |
| `/envelope/triple/object/datatype` | semi-structured | string x6 | 3/59 (5.1%) | 0..n | 1 | A(2):A(6) x6 | xs:string | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/source/one-first` | semi-structured | string(dateTime) x4 | 3/59 (5.1%) | 0..n | 2 | ISO-8601 offset x4 | 2018-04-26T16:40:02.1386Z; 2017-04-26T16:40:02.1386Z | **MULTI_VALUED**, **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/sources/source/two-first` | semi-structured | string(dateTime) x3 | 3/59 (5.1%) | 0..1 | 2 | ISO-8601 offset x3 | 2017-04-26T16:40:02.1386Z; 2018-04-26T16:40:02.1386Z | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/custom/this/a/deep/path` | semi-structured | string x3 | 3/59 (5.1%) | 0..1 | 3 | A(4)_A(5)_9 x3 | deep value 1; deep value 2; deep value 3 | **XML_VS_JSON**, OPTIONAL |
| `/envelope/headers/custom/this/a/deep/ns` | semi-structured | string x3 | 3/59 (5.1%) | 0..1 | 3 | A(8)_A(5)_9 x3 | endswith value 1; endswith value 2; endswith value 3 | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples/triple/subject` | semi-structured | string x9 | 3/59 (5.1%) | 0..n | 3 | 3 different shapes | http://marklogic.com/sm-core/lindsey-jones; http://marklogic.com/sm-core/springfield; http://marklogic.com/sm-core/scranton | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples/triple/predicate` | semi-structured | string x9 | 3/59 (5.1%) | 0..n | 3 | 3 different shapes | http://marklogic.com/sm-core/lives-in; http://marklogic.com/sm-core/ssn; http://marklogic.com/sm-core/is-in | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples/triple/object` | semi-structured | object x6, string x3 | 3/59 (5.1%) | 0..n | 2 | 2 different shapes | http://dbpedia.org/resource/Springfield,_Ohio; http://dbpedia.org/resource/Scranton,_Pennsylvania | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples/triple/object/@datatype` | semi-structured | string x6 | 3/59 (5.1%) | 0..n | 1 | 1 different shapes | http://www.w3.org/2001/XMLSchema#string | **XML_VS_JSON**, OPTIONAL |
| `/envelope/triples/triple/object/#text` | semi-structured | string(integer) x3, string x3 | 3/59 (5.1%) | 0..n | 3 | 9(9) x3, A(12) x2, A(4) x1 | 393225353; Ohio; Pennsylvania | **TYPE_CONFLICT**, **XML_VS_JSON**, OPTIONAL |

##### Ambiguities with evidence

WARN means a decision is needed before the field can be typed; INFO is worth knowing. Every WARN is listed, and every INFO that has evidence; OPTIONAL, ROOT_SPECIFIC and NAMESPACE_VARIANT are in the Fields table (and in full in profile.json). A path that exists in only one format is listed once, at its topmost element.

| Field path | Code | Severity | What was observed | Evidence (document: value) |
|---|---|---|---|---|
| `Address/AddressType` | MULTI_VALUED | WARN | more than one value in 2 of the 55 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/matching/test-data/doc4.xml`: more than one value |
| `Address/AddressType/LocationState` | MULTI_VALUED | WARN | more than one value in 2 of the 55 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/matching/test-data/doc4.xml`: more than one value |
| `Address/AddressType/LocationPostalCode` | TYPE_CONFLICT | WARN | observed integer x52, string x1 | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: "45505"<br>`src/test/ml-modules/root/test/suites/auditing/test-data/doc3.xml`: "04101" |
| `Address/AddressType/LocationPostalCode` | XML_VS_JSON | WARN | JSON carries [number], XML carries [number, string] | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: "45505"<br>`src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "45505" |
| `IncidentCategoryCodeDate` | NEVER_VALUED | WARN | all 47 occurrences are null or empty; no type can be inferred | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: null<br>`examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: (empty) |
| `PersonSSNIdentification/PersonSSNIdentificationType/IdentificationID` | TYPE_CONFLICT | WARN | observed integer x52, string x1 | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: "393225353"<br>`src/test/ml-modules/root/test/suites/auditing/test-data/doc3.xml`: "004189867" |
| `PersonSSNIdentification/PersonSSNIdentificationType/IdentificationID` | XML_VS_JSON | WARN | JSON carries [number], XML carries [number, string] | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: "393225353"<br>`src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "393225353" |
| `/MDM` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/13, XML 14/46) | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: {object: Person} |
| `/envelope/headers/id` | MULTI_VALUED | WARN | more than one value in 35 of the 43 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml`: more than one value |
| `/envelope/headers/sources/source` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/13, XML 32/46) | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml`: {object: name, import-id, user, dateTime} |
| `/envelope/attachments` | NEVER_VALUED | WARN | all 32 occurrences are null or empty; no type can be inferred | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml`: (empty) |
| `Blank` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 1/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: (empty) |
| `Blank` | NEVER_VALUED | WARN | all 1 occurrences are null or empty; no type can be inferred | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: (empty) |
| `ArrayOfVariousThings` | TYPE_CONFLICT | WARN | observed string x5, integer x2, boolean x2 | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: true<br>`src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: 42<br>`src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "string" |
| `ArrayOfVariousThings` | MULTI_VALUED | WARN | more than one value in 2 of the 5 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: more than one value |
| `ArrayOfVariousThings` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 5/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "string" |
| `/envelope/headers/sources/name` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 11/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "SOURCE1" |
| `/envelope/headers/sources/import-id` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 11/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "mdm-import-8cf89514-fb1d-45f1-b95f-8b69f3126f04" |
| `/envelope/headers/sources/user` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 11/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "admin" |
| `/envelope/headers/sources/dateTime` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 11/13, XML 0/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: "2018-04-26T16:40:02.1386Z" |
| `/envelope/triple` | MULTI_VALUED | WARN | more than one value in 3 of the 7 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: more than one value |
| `/envelope/triple` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 7/13, XML 0/46) | `src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: {object: subject, predicate, object} |
| `OnlyOne` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/13, XML 5/46) | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.xml`: "1" |
| `/envelope/headers/custom/this` | MULTI_VALUED | WARN | more than one value in 3 of the 6 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: more than one value |
| `/envelope/headers/custom/this/has` | XML_VS_JSON | WARN | path exists only in JSON documents (JSON 3/13, XML 0/46) | `src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: {object: a} |
| `/envelope/triple/object` | TYPE_CONFLICT | WARN | observed string x3, object x6 | `src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: {object: value, datatype}<br>`src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: "http://dbpedia.org/resource/Springfield,_Ohio" |
| `/envelope/triple/object/value` | TYPE_CONFLICT | WARN | observed integer x3, string x3 | `src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: "393225353"<br>`src/test/ml-modules/root/test/suites/merging-json/test-data/doc1.json`: "Ohio" |
| `/envelope/headers/sources/source/one-first` | MULTI_VALUED | WARN | more than one value in 1 of the 3 records that have it, exactly one in the rest | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: more than one value |
| `/envelope/headers/custom/this/a` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/13, XML 3/46) | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: {object: deep} |
| `/envelope/triples/triple` | XML_VS_JSON | WARN | path exists only in XML documents (JSON 0/13, XML 3/46) | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: {object: subject, predicate, object} |
| `/envelope/triples/triple/object` | TYPE_CONFLICT | WARN | observed string x3, object x6 | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: {object: @datatype, #text}<br>`src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: "http://dbpedia.org/resource/Springfield,_Ohio" |
| `/envelope/triples/triple/object/#text` | TYPE_CONFLICT | WARN | observed integer x3, string x3 | `src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: "393225353"<br>`src/test/ml-modules/root/test/suites/merging-xml/test-data/doc1.xml`: "Ohio" |
| `PersonBirthDate` | DIGITS_OR_DATE | INFO | all 47 values are 8 digits that form a valid yyyyMMdd date; read as a date by inference only, nothing in the documents declares it | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: 19801001 |
| `CaseAmount` | XML_VS_JSON | INFO | JSON declares [decimal] natively; XML carries the same values as untyped text | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: "4364.83"<br>`src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json`: 1287.9 |
| `Revenues/RevenuesType/Revenue` | NULLABLE | INFO | JSON null 2 times, empty element or empty string 19 times | `src/test/ml-modules/root/test/suites/matching-json/test-data/doc1.json`: null<br>`examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: (empty) |
| `CaseStartDate` | DIGITS_OR_DATE | INFO | all 47 values are 8 digits that form a valid yyyyMMdd date; read as a date by inference only, nothing in the documents declares it | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml`: 20110406 |
| `/envelope/headers/sources/source/import-id` | NULLABLE | INFO | JSON null 0 times, empty element or empty string 2 times | `src/test/ml-modules/root/test/suites/merge-double-notify/test-data/doc1.xml`: (empty) |
| `/envelope/triples` | NULLABLE | INFO | JSON null 0 times, empty element or empty string 29 times | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml`: (empty) |

#### Collection `organization`

- Documents read: 40 {JSON=40}
- Documents whose bytes repeat an earlier document: 0
- Records profiled: 40 {JSON=40}
- Documents not profiled: 0
- Record roots: `/organization`, `/org`
- Leaf fields by classification: {structured=7, semi-structured=2, unstructured=3}
- Ambiguities by code: {OPTIONAL=15, ROOT_SPECIFIC=13}

##### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/organization` | JSON | 20 | `examples/dhf-flow/data/Organizations/Source1/org1.json` |
| `/org` | JSON | 20 | `examples/dhf-flow/data/Organizations/Source2/orgA.json` |

##### Fields

Paths without a leading `/` are relative to the record root; paths with one are outside it. Containers (paths that only hold nested objects) are omitted here and kept in the JSON report.

| Field path | Class | Observed types | Presence | Card. | Distinct | Formats | Examples | Ambiguities |
|---|---|---|---:|---|---:|---|---|---|
| `orgName` | structured | string x20 | 20/40 (50.0%) | 0..1 | 20 | A(7) x8, A(8) x3, A(9) x3, A(6) x3, A(5) x2, A(3) x1 | Besto; Glasstep; Digigen | ROOT_SPECIFIC, OPTIONAL |
| `type` | structured | string x20 | 20/40 (50.0%) | 0..1 | 4 | A(3)_A(6) x6, A(9) x5, A(6)_A(6) x5, A(3)_A(3)_A(6) x4 | For Profit; Nonprofit; Public Sector | ROOT_SPECIFIC, OPTIONAL |
| `form` | structured | string x20 | 20/40 (50.0%) | 0..1 | 4 | A_A(4) x12, A(4)_A(10) x4, A(3) x4 | C Corp; S Corp; Sole Proprietor | ROOT_SPECIFIC, OPTIONAL |
| `mission` | unstructured | text x20 | 20/40 (50.0%) | 0..1 | 20 |  | Excepteur deserunt proident consectetur fugiat. Proident nostrud paria...; Labore irure excepteur eu sunt laborum ullamco do. Culpa in ut anim ul...; Aliquip tempor officia nostrud adipisicing id esse fugiat. Lorem occae... | ROOT_SPECIFIC, OPTIONAL |
| `offices/officeName` | semi-structured | string x74 | 20/40 (50.0%) | 0..n | 40 | 12 different shapes | Adipisicing; Excepteur; Consectetur | ROOT_SPECIFIC, OPTIONAL |
| `offices/phone` | semi-structured | string x74 | 20/40 (50.0%) | 0..n | 74 | +9_(9(3))_9(3)-9(4) x74 | +1 (893) 576-2744; +1 (829) 478-3966; +1 (973) 443-3885 | ROOT_SPECIFIC, OPTIONAL |
| `offices/address` | unstructured | text x74 | 20/40 (50.0%) | 0..n | 74 |  | 897 Bryant Street, Gilmore, Delaware, 5147; 257 Taylor Street, Chaparrito, Oregon, 6645; 799 Woodruff Avenue, Carlos, Georgia, 8306 | ROOT_SPECIFIC, OPTIONAL |
| `companyName` | structured | string x20 | 20/40 (50.0%) | 0..1 | 20 | A(8) x5, A(9) x5, A(5) x4, A(7) x3, A(6) x3 | Besto; Portico; Eternis | ROOT_SPECIFIC, OPTIONAL |
| `intent` | structured | string x20 | 20/40 (50.0%) | 0..1 | 4 | A(3)_A(6) x8, A(3)_A(3)_A(6) x7, A(9) x3, A(6)_A(6) x2 | For Profit; Not For Profit; Public Sector | ROOT_SPECIFIC, OPTIONAL |
| `taxStructure` | structured | string x20 | 20/40 (50.0%) | 0..1 | 4 | A(10)-A_A(11) x12, A(7)_A(9)_A(7) x6, A(4)_A(10) x2 | subchapter-c corporation; limited liability company; subchapter-s corporation | ROOT_SPECIFIC, OPTIONAL |
| `missionStatement` | unstructured | text x20 | 20/40 (50.0%) | 0..1 | 20 |  | In minim sunt ipsum reprehenderit do. Culpa incididunt enim est elit. ...; Sint tempor elit culpa magna duis anim Lorem sunt esse. Aliquip non re...; Ex est ex nisi minim ad eu sint id. Ipsum aliqua deserunt voluptate eu... | ROOT_SPECIFIC, OPTIONAL |
| `primaryPhone` | structured | string x20 | 20/40 (50.0%) | 0..1 | 20 | +9_(9(3))_9(3)-9(4) x20 | +1 (922) 599-3216; +1 (902) 434-2432; +1 (942) 536-2136 | ROOT_SPECIFIC, OPTIONAL |

##### Ambiguities with evidence

WARN means a decision is needed before the field can be typed; INFO is worth knowing. Every WARN is listed, and every INFO that has evidence; OPTIONAL, ROOT_SPECIFIC and NAMESPACE_VARIANT are in the Fields table (and in full in profile.json). A path that exists in only one format is listed once, at its topmost element.

| Field path | Code | Severity | What was observed | Evidence (document: value) |
|---|---|---|---|---|
<!-- END:profile-repo -->

</details>

What the repository corpus shows even though it is regular: person documents arrive in several root
shapes (bare `MDM`, a JSON envelope, XML envelopes in different namespaces); postal codes and
identification numbers are all digits but include values with a leading zero, so they are not
numbers; birth and case dates are eight-digit strings that nothing declares to be dates; the two
organization sources name the same things differently. The counts are in the output above.

## 2. Decisions: one reviewed file drives everything after it

The profiler writes a draft, [`out/synthetic/decisions.proposed.json`](out/synthetic/decisions.proposed.json).
The draft is conservative: a field becomes a typed column only if the profile found a single type and
no WARN; free text goes to full text; everything else is parked in JSONB. A person then edits it into
`decisions.json`, which is the only input to extraction and to the consumer contract. In this example
that person was the author of this module, standing in for a data owner.

Each field gets one of three roles: `column` (typed PostgreSQL column), `jsonb` (kept as found) or
`fulltext` (indexed in OpenSearch). Anything under the record root that no decision mentions is kept
under `variable._unmapped`. A field may list alternative source paths when formats or sources name it
differently.

Decisions for the SYNTHETIC corpus ([`corpora/synthetic/decisions.json`](corpora/synthetic/decisions.json)):

<!-- BEGIN:decisions-synthetic -->
| Entity | Field | Source path(s) | Decision | Why |
|---|---|---|---|---|
| `incident` | `incident_id` | `id`, `@id` | column text, required | JSON writes the identifier as the field id, XML as the attribute id; same meaning, so one column. A record without an identifier cannot be addressed and is rejected. |
| `incident` | `status` | `status` | column text | Kept exactly as written. The profile shows case variants (open / Open, closed / CLOSED); folding them would be a coercion, so consumers get the source value and the dictionary says so. |
| `incident` | `severity` | `severity` | column integer | 47 of 49 values are whole numbers, written natively or as digits in a string; both are accepted because the conversion is lossless. Words such as 'high' and lists of values are rejected, not mapped. |
| `incident` | `reported_date` | `reportedDate` | column date<br>accepts `yyyy-MM-dd`, `yyyyMMdd`, `d MMM yyyy`, `slash-unambiguous` | Four formats are in use. Slash dates appear in both month-first and day-first order, so a slash date is accepted only when one order is impossible; the rest are rejected as ambiguous. |
| `incident` | `closed_date` | `closedDate` | column date<br>accepts `yyyy-MM-dd` | One format observed, optional. |
| `incident` | `site` | `site` | jsonb | Sometimes a bare code, sometimes code plus name, and XML puts the code in an attribute. Kept as found. |
| `incident` | `reporter` | `reporter` | jsonb | Names come as 'Given Family', 'Family, Given' or a given/family object. Splitting a free-form name is guesswork, so it is kept as found. |
| `incident` | `tags` | `tags`, `tag` | jsonb | JSON has tags as a string or an array, XML has repeated tag elements. Kept as found. |
| `incident` | `estimated_cost` | `estimatedCost` | jsonb | Numbers, '1,201.00' and 'USD 720' are mixed and no currency is declared for the plain numbers. Not safe to type; kept as found. |
| `incident` | `narrative` | `narrative` | fulltext | Free text. XML narratives with inline markup are flattened to their text for search; the markup survives in the preserved original. |
| `incident` | `notes` | `notes`, `note` | fulltext | Free text, zero to many per record; JSON calls it notes, XML repeats note elements, some with an author attribute. |
<!-- END:decisions-synthetic -->

<details>
<summary>Decisions for the repository corpus (<code>corpora/repo/decisions.json</code>)</summary>

<!-- BEGIN:decisions-repo -->
| Entity | Field | Source path(s) | Decision | Why |
|---|---|---|---|---|
| `person` | `person_id` | `id` | column text | All digits, but an identifier, not a quantity; kept as text. |
| `person` | `surname` | `PersonName/PersonNameType/PersonSurName` | column text | Single string wherever present. |
| `person` | `given_name` | `PersonName/PersonNameType/PersonGivenName` | column text | Single string wherever present. |
| `person` | `birth_date` | `PersonBirthDate` | column date<br>accepts `yyyyMMdd` | Every value is 8 digits forming a valid date and the element name says date; read as yyyyMMdd. This is a decision, the documents do not declare it. |
| `person` | `sex` | `PersonSex` | column text | One-letter code, present in under half of the records. |
| `person` | `case_amount` | `CaseAmount` | column decimal | JSON number, XML decimal text; both convert without loss. |
| `person` | `case_start_date` | `CaseStartDate` | column date<br>accepts `yyyyMMdd` | Same reasoning as birth_date. |
| `person` | `identification_id` | `PersonSSNIdentification/PersonSSNIdentificationType/IdentificationID` | column text | The profile found a value with a leading zero; an integer column would drop it. Text. |
| `person` | `state` | `Address/AddressType/LocationState` | column text | Two-letter code. The profile found records with more than one state; a record has one state column, so those are rejected rather than one value being picked. |
| `person` | `city` | `Address/AddressType/LocationCityName` | column text | Single string. |
| `person` | `postal_code` | `Address/AddressType/LocationPostalCode` | column text | The profile found a postal code with a leading zero; an integer column would drop it. Text. |
| `person` | `revenue` | `Revenues/RevenuesType/Revenue` | column decimal | Empty or null in 21 of 47 occurrences, otherwise a number; nullable decimal. |
| `person` | `sources` | `/envelope/headers/sources` | jsonb | Provenance header outside the record. XML nests a source element, JSON does not; kept as found. |
| `person` | `various_things` | `ArrayOfVariousThings` | jsonb | A fixture array that mixes strings, numbers and booleans; kept as found. |
| `organization` | `name` | `orgName`, `companyName` | column text, required | Source1 calls it orgName, Source2 companyName; each is present in exactly its own half of the records. |
| `organization` | `org_type` | `type`, `intent` | column text | Same idea under two names. The vocabularies differ (Nonprofit vs Not For Profit) and are not reconciled here. |
| `organization` | `legal_form` | `form`, `taxStructure` | column text | Same idea under two names; vocabularies differ (C Corp vs subchapter-c corporation) and are kept as written. |
| `organization` | `primary_phone` | `primaryPhone` | column text | Only Source2 has it; one phone format observed. |
| `organization` | `offices` | `offices` | jsonb | Only Source1 has it: a list of offices, each with a name, a phone and a one-line address. |
| `organization` | `mission` | `mission`, `missionStatement` | fulltext | Free text under two names. |
<!-- END:decisions-repo -->

</details>

## 3. Extraction: typed columns, JSONB, original preserved, rejects with reasons

```bash
SD_JDBC_PASSWORD=... java -jar target/schema-discovery-0.1.0.jar load --corpus corpora/synthetic/corpus.json \
  --decisions corpora/synthetic/decisions.json --jdbc-url jdbc:postgresql://localhost:5432/sd \
  --jdbc-user sd --opensearch-url http://localhost:9200
```

Where each part of a document goes:

| Part | Destination |
|---|---|
| The document itself, unchanged | `sd_source_document.content` (BYTEA) with its SHA-256, for loaded and rejected documents alike |
| Fields decided as `column` | typed columns of `sd_<entity>` (TEXT, BIGINT, NUMERIC, DATE) |
| Fields decided as `jsonb`, and everything unmapped | `sd_<entity>.variable` (JSONB), as found |
| Fields decided as `fulltext` | OpenSearch index `sd_<entity>` (english analyzer); a copy in `sd_<entity>.fulltext` so the index can be rebuilt |
| Documents that do not fit | `sd_reject`: one row per reason, with the field, source path and offending value |

A document ends up in exactly one of two places, its entity table or the rejects table, and all its
reasons are recorded, not just the first.

What "lossless only" means in the extractor:

- integer column: a JSON integer, or a string of digits with no leading zero. `"007"`, `3.5`, `"high"` are rejected.
- decimal column: a JSON number or a plain decimal string. `"1,200.50"` is rejected.
- date column: only the formats the decision lists, parsed strictly. A slash date that is valid in both
  day/month orders is rejected as `AMBIGUOUS_DATE`.
- text column: the string as written, no case folding. JSON strings are not trimmed; XML element text
  has its surrounding whitespace removed, because indentation in XML is not data.
- one value expected, several found: rejected as `CARDINALITY`, even when the values are equal.

Reject reasons: `PARSE_ERROR`, `NO_RECORD_ROOT`, `MULTIPLE_RECORD_ROOTS`, `MISSING_REQUIRED`,
`AMBIGUOUS_SOURCE`, `CARDINALITY`, `SHAPE_MISMATCH`, `TYPE_MISMATCH`, `AMBIGUOUS_DATE`,
`UNSUPPORTED_DATE_FORMAT`, `UNSUPPORTED_CHARACTER`.

DDL generated from the SYNTHETIC decisions (`java -jar ... ddl --decisions ...`):

<!-- BEGIN:ddl-synthetic -->
```sql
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

CREATE TABLE IF NOT EXISTS sd_incident (
  doc_id        TEXT PRIMARY KEY REFERENCES sd_source_document (doc_id) ON DELETE CASCADE,
  source_format TEXT NOT NULL,
  record_root   TEXT NOT NULL,
  incident_id TEXT NOT NULL,
  status TEXT,
  severity BIGINT,
  reported_date DATE,
  closed_date DATE,
  variable      JSONB NOT NULL,
  fulltext      JSONB NOT NULL
);
```
<!-- END:ddl-synthetic -->

Result of loading both corpora (from `out/*/load-summary.json`):

<!-- BEGIN:load-summary -->
| Corpus | Entity | Documents read | Loaded (typed row + JSONB) | Rejected documents | Reject rows by reason | Indexed in OpenSearch |
|---|---|---:|---:|---:|---|---:|
| repo | `person` | 82 | 57 | 25 | CARDINALITY 2, NO_RECORD_ROOT 23 | 57 |
| repo | `organization` | 40 | 40 | 0 | none | 40 |
| synthetic (SYNTHETIC) | `incident` | 52 | 39 | 13 | AMBIGUOUS_DATE 5, CARDINALITY 1, MISSING_REQUIRED 2, NO_RECORD_ROOT 1, PARSE_ERROR 2, TYPE_MISMATCH 3 | 39 |
<!-- END:load-summary -->

The repository corpus has rejects too. Most are fixture documents under the person globs that hold
some other entity or no record at all (`NO_RECORD_ROOT`); the rest are person fixtures that carry the
state element twice:

<!-- BEGIN:api-rejects-person -->
```text
### GET /api/rejects?entity=person&reason=CARDINALITY
[
    {
        "docId": "b039f84eb4a9a46c",
        "docUri": "src/test/ml-modules/root/test/suites/matching/test-data/doc4.xml",
        "entity": "person",
        "reasonCode": "CARDINALITY",
        "field": "state",
        "sourcePath": "Address/AddressType/LocationState",
        "offendingValue": "2 values",
        "detail": "a single-valued column was decided, but the document carries 2 values"
    },
    {
        "docId": "9fbc8909d01848ed",
        "docUri": "src/test/ml-modules/root/test/suites/matching/test-data/namespaced-doc4.xml",
        "entity": "person",
        "reasonCode": "CARDINALITY",
        "field": "state",
        "sourcePath": "Address/AddressType/LocationState",
        "offendingValue": "2 values",
        "detail": "a single-valued column was decided, but the document carries 2 values"
    }
]
```
<!-- END:api-rejects-person -->

## 4. Consumer contract: what you get and how far to trust it

`java -jar target/schema-discovery-0.1.0.jar serve` starts the API. It must point at the database
and OpenSearch the load wrote to: pass `--spring.datasource.url=...`, `--spring.datasource.username=...`
and `--sd.opensearch-url=...`, and set the password in the environment variable
`SPRING_DATASOURCE_PASSWORD` (the built-in defaults are placeholders).

| Endpoint | Purpose |
|---|---|
| `GET /api/entities` | entities, with links to their contract; the synthetic one is flagged |
| `GET /api/entities/{entity}/schema` | generated JSON Schema (2020-12) of one record, with `x-source-paths`, `x-presence-rate`, `x-classification`, `x-trust`, `x-known-ambiguities` per field |
| `GET /api/entities/{entity}/dictionary` (`.md` for Markdown) | generated data dictionary, plus live counts of loaded and rejected documents per field |
| `GET /api/entities/{entity}/records?q=...&filter=...` | **structured filter and full-text query in one call** |
| `GET /api/entities/{entity}/records/{docId}` | one record |
| `GET /api/documents/{docId}/original` | the source document, byte for byte, loaded or rejected |
| `GET /api/rejects?entity=...&reason=...` | what did not fit, and why |
| `GET /v3/api-docs` | OpenAPI document (a copy from the run is in [`out/openapi.json`](out/openapi.json)) |

Generated artefacts from the run: [`out/openapi.json`](out/openapi.json),
JSON Schemas [`incident`](out/synthetic/contract/incident.schema.json),
[`person`](out/repo/contract/person.schema.json), [`organization`](out/repo/contract/organization.schema.json),
and data dictionaries [`incident`](out/synthetic/contract/incident.dictionary.md),
[`person`](out/repo/contract/person.dictionary.md), [`organization`](out/repo/contract/organization.dictionary.md).

### The combined endpoint

`filter` is repeatable and takes `column:value`, `column>=value` or `column<=value` on typed columns;
values are parsed as the column's type. `q` is a full-text query over the entity's unstructured fields;
all terms must match. Filters run in PostgreSQL, `q` runs in OpenSearch, a record must satisfy both,
and results are ordered by relevance. Real request and response from the run (first two of the hits):

<!-- BEGIN:api-combined -->
```text
### GET /api/entities/incident/records?q=overheating&filter=status:open&limit=2
{
    "entity": "incident",
    "q": "overheating",
    "filters": [
        "status:open"
    ],
    "total": 3,
    "offset": 0,
    "limit": 2,
    "fullTextHitsCapped": false,
    "items": [
        {
            "score": 1.2355996,
            "highlights": {
                "narrative": [
                    "During the morning round the operator noticed that valve 12 was <em>overheating</em>."
                ]
            },
            "record": {
                "doc_id": "9667c6530de38d8a",
                "doc_uri": "documents/incident-0002.xml",
                "source_format": "XML",
                "record_root": "/incident",
                "incident_id": "INC-0002",
                "status": "open",
                "severity": 3,
                "reported_date": "2024-01-07",
                "closed_date": null,
                "variable": {
                    "site": {
                        "#text": "Depot",
                        "@code": "S-03"
                    },
                    "reporter": "Riley Example",
                    "_unmapped": {
                        "details": {
                            "shift": "day",
                            "checklist": {
                                "lockout": "yes"
                            }
                        },
                        "@synthetic": "true"
                    },
                    "estimated_cost": "USD 720"
                },
                "fulltext": {
                    "narrative": [
                        "During the morning round the operator noticed that valve 12 was overheating. The unit was isolated and a work request was raised for the next shift. No injuries were reported."
                    ]
                }
            }
        },
        {
            "score": 1.2355996,
            "highlights": {
                "narrative": [
                    "During the morning round the operator noticed that valve 12 was <em>overheating</em>."
                ]
            },
            "record": {
                "doc_id": "e8bc35783632807b",
                "doc_uri": "documents/incident-0026.xml",
                "source_format": "XML",
                "record_root": "/incident",
                "incident_id": "INC-0026",
                "status": "open",
                "severity": 2,
                "reported_date": "2024-03-19",
                "closed_date": null,
                "variable": {
                    "site": {
                        "#text": "Depot",
                        "@code": "S-03"
                    },
                    "reporter": "Jordan Example",
                    "_unmapped": {
                        "details": {
                            "shift": "day",
                            "checklist": {
                                "lockout": "yes"
                            }
                        },
                        "@synthetic": "true"
                    },
                    "estimated_cost": "1,226.00"
                },
                "fulltext": {
                    "narrative": [
                        "During the morning round the operator noticed that valve 12 was overheating. The unit was isolated and a work request was raised for the next shift. No injuries were reported."
                    ]
                }
            }
        }
    ]
}
```
<!-- END:api-combined -->

### The data dictionary (SYNTHETIC entity `incident`)

Generated from `profile.json` and `decisions.json`. The trust column is a rule, not a score; the rules
are listed under the table.

<!-- BEGIN:dictionary-incident -->
### Data dictionary: `incident` (SYNTHETIC corpus)

Corpus `synthetic`, table `sd_incident`. 49 of 52 documents were profiled as records. Presence is measured over those records.

| Field | Type | Stored in | Source path(s) | Presence | Class | Trust | Known ambiguity | Decision |
|---|---|---|---|---:|---|---|---|---|
| `incident_id` | text, required | PostgreSQL column sd_incident.incident_id TEXT NOT NULL | `id`, `@id` | 47/49 (95.9%) | semi-structured | typed-after-decision | **XML_VS_JSON** (`id`): path exists only in JSON documents (JSON 24/25, XML 0/24)<br>OPTIONAL (`id`): present in 24 of 49 records<br>**XML_VS_JSON** (`@id`): path exists only in XML documents (JSON 0/25, XML 23/24)<br>OPTIONAL (`@id`): present in 23 of 49 records | column text: JSON writes the identifier as the field id, XML as the attribute id; same meaning, so one column. A record without an identifier cannot be addressed and is rejected. |
| `status` | text | PostgreSQL column sd_incident.status TEXT | `status` | 49/49 (100.0%) | structured | typed-clean | CASE_VARIANTS: values that differ only by letter case or spacing: CLOSED / closed; Open / open | column text: Kept exactly as written. The profile shows case variants (open / Open, closed / CLOSED); folding them would be a coercion, so consumers get the source value and the dictionary says so. |
| `severity` | integer | PostgreSQL column sd_incident.severity BIGINT | `severity` | 48/49 (98.0%) | semi-structured | typed-after-decision | **TYPE_CONFLICT**: observed integer x47, string x2<br>**SCALAR_VS_ARRAY**: JSON array in 1 documents, single value in 24<br>**MULTI_VALUED**: more than one value in 1 of the 48 records that have it, exactly one in the rest<br>**REPRESENTATION_CONFLICT**: JSON writes integer natively 13 times and as a quoted string 12 times<br>XML_VS_JSON: JSON declares [integer] natively; XML carries the same values as untyped text<br>OPTIONAL: present in 48 of 49 records | column integer: 47 of 49 values are whole numbers, written natively or as digits in a string; both are accepted because the conversion is lossless. Words such as 'high' and lists of values are rejected, not mapped. |
| `reported_date` | date | PostgreSQL column sd_incident.reported_date DATE | `reportedDate` | 43/49 (87.8%) | semi-structured | typed-after-decision | **TYPE_CONFLICT**: observed date x42, string x1<br>**DATE_FORMAT_CONFLICT**: date formats {yyyy-MM-dd=18, yyyyMMdd=6, d MMM yyyy=6, slash=12}<br>**DAY_MONTH_ORDER**: slash dates: 3 only valid month-first, 4 only valid day-first, 5 valid either way<br>**XML_VS_JSON**: JSON carries [date], XML carries [date, string]<br>OPTIONAL: present in 43 of 49 records | column date, accepted date formats [yyyy-MM-dd, yyyyMMdd, d MMM yyyy, slash-unambiguous]: Four formats are in use. Slash dates appear in both month-first and day-first order, so a slash date is accepted only when one order is impossible; the rest are rejected as ambiguous. |
| `closed_date` | date | PostgreSQL column sd_incident.closed_date DATE | `closedDate` | 24/49 (49.0%) | structured | typed-clean | OPTIONAL: present in 24 of 49 records | column date, accepted date formats [yyyy-MM-dd]: One format observed, optional. |
| `variable.site` | json (as found) | PostgreSQL JSONB sd_incident.variable | `site` | 48/49 (98.0%) | semi-structured | as-found | **TYPE_CONFLICT**: observed string x16, object x32<br>OPTIONAL: present in 48 of 49 records | jsonb: Sometimes a bare code, sometimes code plus name, and XML puts the code in an attribute. Kept as found. |
| `variable.reporter` | json (as found) | PostgreSQL JSONB sd_incident.variable | `reporter` | 48/49 (98.0%) | semi-structured | as-found | **TYPE_CONFLICT**: observed string x24, object x24<br>OPTIONAL: present in 48 of 49 records | jsonb: Names come as 'Given Family', 'Family, Given' or a given/family object. Splitting a free-form name is guesswork, so it is kept as found. |
| `variable.tags` | json (as found) | PostgreSQL JSONB sd_incident.variable | `tags`, `tag` | 32/49 (65.3%) | semi-structured | as-found | **SCALAR_VS_ARRAY** (`tags`): JSON array in 8 documents, single value in 8<br>**MULTI_VALUED** (`tags`): more than one value in 7 of the 16 records that have it, exactly one in the rest<br>**XML_VS_JSON** (`tags`): path exists only in JSON documents (JSON 16/25, XML 0/24)<br>OPTIONAL (`tags`): present in 16 of 49 records<br>**MULTI_VALUED** (`tag`): more than one value in 8 of the 16 records that have it, exactly one in the rest<br>**XML_VS_JSON** (`tag`): path exists only in XML documents (JSON 0/25, XML 16/24)<br>OPTIONAL (`tag`): present in 16 of 49 records | jsonb: JSON has tags as a string or an array, XML has repeated tag elements. Kept as found. |
| `variable.estimated_cost` | json (as found) | PostgreSQL JSONB sd_incident.variable | `estimatedCost` | 39/49 (79.6%) | semi-structured | as-found | **TYPE_CONFLICT**: observed string x20, decimal x9<br>XML_VS_JSON: JSON declares [decimal] natively; XML carries the same values as untyped text<br>OPTIONAL: present in 39 of 49 records<br>NULLABLE: JSON null 5 times, empty element or empty string 5 times | jsonb: Numbers, '1,201.00' and 'USD 720' are mixed and no currency is declared for the plain numbers. Not safe to type; kept as found. |
| `fulltext.narrative` | array of text | OpenSearch index sd_incident field narrative (text, english analyzer); copy in PostgreSQL sd_incident.fulltext | `narrative` | 48/49 (98.0%) | unstructured | free-text | **MIXED_CONTENT**: 11 of 48 occurrences interleave text with child elements<br>**XML_VS_JSON**: JSON carries [text], XML carries [mixed, text]<br>OPTIONAL: present in 48 of 49 records | fulltext: Free text. XML narratives with inline markup are flattened to their text for search; the markup survives in the preserved original. |
| `fulltext.notes` | array of text | OpenSearch index sd_incident field notes (text, english analyzer); copy in PostgreSQL sd_incident.fulltext | `notes`, `note` | 32/49 (65.3%) | unstructured | free-text | **SCALAR_VS_ARRAY** (`notes`): JSON array in 8 documents, single value in 8<br>**MULTI_VALUED** (`notes`): more than one value in 8 of the 16 records that have it, exactly one in the rest<br>**XML_VS_JSON** (`notes`): path exists only in JSON documents (JSON 16/25, XML 0/24)<br>OPTIONAL (`notes`): present in 16 of 49 records<br>**TYPE_CONFLICT** (`note`): observed text x16, object x8<br>**MULTI_VALUED** (`note`): more than one value in 8 of the 16 records that have it, exactly one in the rest<br>**XML_VS_JSON** (`note`): path exists only in XML documents (JSON 0/25, XML 16/24)<br>OPTIONAL (`note`): present in 16 of 49 records | fulltext: Free text, zero to many per record; JSON calls it notes, XML repeats note elements, some with an author attribute. |
| `variable._unmapped.synthetic` | json (as found) | PostgreSQL JSONB sd_incident.variable | `synthetic` | 25/49 (51.0%) | semi-structured | unmapped | **XML_VS_JSON**: path exists only in JSON documents (JSON 25/25, XML 0/24)<br>OPTIONAL: present in 25 of 49 records | no decision: kept as found |
| `variable._unmapped.details/asset/type` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/asset/type` | 24/49 (49.0%) | structured | unmapped | OPTIONAL: present in 24 of 49 records | no decision: kept as found |
| `variable._unmapped.details/readings/t` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/readings/t` | 12/49 (24.5%) | semi-structured | unmapped | **XML_VS_JSON**: path exists only in JSON documents (JSON 12/25, XML 0/24)<br>OPTIONAL: present in 12 of 49 records | no decision: kept as found |
| `variable._unmapped.details/readings/psi` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/readings/psi` | 12/49 (24.5%) | semi-structured | unmapped | **TYPE_CONFLICT**: observed decimal x12, string x12<br>**XML_VS_JSON**: path exists only in JSON documents (JSON 12/25, XML 0/24)<br>OPTIONAL: present in 12 of 49 records | no decision: kept as found |
| `variable._unmapped.@synthetic` | json (as found) | PostgreSQL JSONB sd_incident.variable | `@synthetic` | 24/49 (49.0%) | semi-structured | unmapped | **XML_VS_JSON**: path exists only in XML documents (JSON 0/25, XML 24/24)<br>OPTIONAL: present in 24 of 49 records | no decision: kept as found |
| `variable._unmapped.details/shift` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/shift` | 12/49 (24.5%) | structured | unmapped | OPTIONAL: present in 12 of 49 records | no decision: kept as found |
| `variable._unmapped.details/checklist/lockout` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/checklist/lockout` | 12/49 (24.5%) | semi-structured | unmapped | **TYPE_CONFLICT**: observed string x6, boolean x6<br>**XML_VS_JSON**: JSON carries [boolean], XML carries [string]<br>OPTIONAL: present in 12 of 49 records | no decision: kept as found |
| `variable._unmapped.details/checklist/permit` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/checklist/permit` | 6/49 (12.2%) | semi-structured | unmapped | **XML_VS_JSON**: path exists only in JSON documents (JSON 6/25, XML 0/24)<br>OPTIONAL: present in 6 of 49 records | no decision: kept as found |
| `variable._unmapped.details/asset/serial` | json (as found) | PostgreSQL JSONB sd_incident.variable | `details/asset/serial` | 12/49 (24.5%) | semi-structured | unmapped | **XML_VS_JSON**: path exists only in XML documents (JSON 0/25, XML 12/24)<br>OPTIONAL: present in 12 of 49 records | no decision: kept as found |

Trust levels: `typed-clean` typed column, nothing ambiguous was observed; `typed-after-decision` typed column over an ambiguous source, non-conforming records were rejected; `as-found` JSONB exactly as the source had it, variants listed; `free-text` searchable text; `unmapped` no decision, kept as found; `original-only` not extracted, read the original document.
<!-- END:dictionary-incident -->

The API adds what happened at load time, so a consumer can see how many documents each field cost:

<!-- BEGIN:api-load-status -->
```text
### GET /api/entities/incident/dictionary  (load status only)
{
    "documents": 52,
    "loaded": 39,
    "rejected": 13,
    "rejectsByField": {
        "(document)": 3,
        "incident_id": 2,
        "reported_date": 6,
        "severity": 3
    }
}
```
<!-- END:api-load-status -->

## How to run it

Needs JDK 21 or newer, Maven 3.6.3 or newer and Docker. This module has its own Maven build and is
not part of the repository's root Gradle build.

```bash
cd migration/schema-discovery
mvn -B clean package            # compiles, runs all tests (Testcontainers starts PostgreSQL and OpenSearch), builds the jar
./scripts/run-end-to-end.sh     # CLI flow against throwaway containers: profile, contract, load, serve, requests; writes out/
./scripts/embed-readme.py       # copies the results into this README
```

| Path | Content |
|---|---|
| `src/main/java/schemadiscovery/profile` | profiler, Markdown report |
| `src/main/java/schemadiscovery/decide` | decisions model, draft proposer |
| `src/main/java/schemadiscovery/extract` | extractor, DDL, loader, minimal OpenSearch client |
| `src/main/java/schemadiscovery/contract` | data dictionary and JSON Schema generators |
| `src/main/java/schemadiscovery/api` | Spring Boot API |
| `src/main/java/schemadiscovery/synthetic` | generator of the SYNTHETIC corpus |
| `corpora/` | corpus definitions, reviewed decisions, SYNTHETIC documents |
| `out/` | everything the runs produced, including raw test output |

## Tests

JUnit 5 with Testcontainers (`postgres:16-alpine`, `opensearchproject/opensearch:2.19.1`).

| Class | Covers | Needs containers |
|---|---|---|
| `ProfilerTest` | types, presence, cardinality, formats, each ambiguity code with evidence, classification, both corpora, draft decisions | no |
| `ExtractorTest` | typed conversion, JSONB, full text, every reject reason, named SYNTHETIC documents | no |
| `ExtractionLoadTest` | originals byte for byte, one destination per document, exact SYNTHETIC rejects, column types, OpenSearch search, repeatable load | PostgreSQL, OpenSearch |
| `ApiTest` | combined filter + full-text, typed filters, JSON Schema validation of every returned record, data dictionary, rejects, originals, OpenAPI | PostgreSQL, OpenSearch |

Expected values for the SYNTHETIC corpus are derived from the generator's rules (the derivation is in
a comment next to each assertion), not copied from a run.

Maven's summary from the run ([`out/test-output.txt`](out/test-output.txt) is the complete raw output):

<!-- BEGIN:maven-summary -->
```text
[INFO] Running schemadiscovery.ExtractorTest
[INFO] Tests run: 18, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.483 s -- in schemadiscovery.ExtractorTest
[INFO] Running schemadiscovery.ProfilerTest
[INFO] Tests run: 18, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.357 s -- in schemadiscovery.ProfilerTest
[INFO] Running schemadiscovery.ApiTest
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 13.57 s -- in schemadiscovery.ApiTest
[INFO] Running schemadiscovery.ExtractionLoadTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.388 s -- in schemadiscovery.ExtractionLoadTest
[INFO] Tests run: 54, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
[INFO] Total time:  17.925 s
```
<!-- END:maven-summary -->

Every test case, from the Surefire XML reports ([`out/test-cases.txt`](out/test-cases.txt)):

<!-- BEGIN:test-cases -->
```text
schemadiscovery.ApiTest: tests=10 failures=0 errors=0 skipped=0 time=13.57s
  PASS  combinesStructuredFilterWithFullTextQuery  (0.598s)
  PASS  singleRecordAndErrors  (0.035s)
  PASS  combinedSearchWorksOnTheRepositoryCorpus  (0.028s)
  PASS  everyRecordTheApiReturnsValidatesAgainstTheGeneratedJsonSchema  (0.122s)
  PASS  rejectsAreVisibleToTheConsumerWithReasonAndOriginal  (0.031s)
  PASS  listsEntitiesAndLabelsTheSyntheticOne  (0.005s)
  PASS  typedFiltersCompareAsTypes  (0.015s)
  PASS  openApiDocumentDescribesTheEndpoints  (0.15s)
  PASS  dataDictionaryTellsTheConsumerWhatEachFieldIsAndHowFarToTrustIt  (0.023s)
  PASS  fullTextFindsWordsInsideXmlMixedContentAndInNotes  (0.034s)
schemadiscovery.ExtractionLoadTest: tests=8 failures=0 errors=0 skipped=0 time=0.388s
  PASS  structuredFieldsAreTypedColumnsAndVariablePartsAreJsonb  (0.035s)
  PASS  everyDocumentIsPreservedByteForByteWhetherLoadedOrRejected  (0.084s)
  PASS  loadSummaryIsWrittenForTheReadme  (0.001s)
  PASS  syntheticRejectsAreExactlyTheDocumentsThatDoNotFitEachWithItsReason  (0.013s)
  PASS  rejectRowsCarryFieldPathAndOffendingValue  (0.01s)
  PASS  everyDocumentEndsUpInExactlyOnePlace  (0.047s)
  PASS  loadIsRepeatableWithoutDuplicates  (0.163s)
  PASS  unstructuredTextIsSearchableInOpenSearch  (0.033s)
schemadiscovery.ExtractorTest: tests=18 failures=0 errors=0 skipped=0 time=0.483s
  PASS  nulCharacterIsRejectedInsteadOfFailingTheWholeLoad  (0.153s)
  PASS  structuralMisfitsAreRejectedWithTheReason  (0.052s)
  PASS  documentLevelMisfits  (0.021s)
  PASS  reservedFieldNamesAreRefused  (0.003s)
  PASS  fieldsOutsideTheRecordRootUseAbsolutePaths  (0.021s)
  PASS  requiredIsRefusedOnFieldsThatAreNotColumns  (0.001s)
  PASS  typedColumnsJsonbFullTextAndUnmappedFromJson  (0.005s)
  PASS  datesAreParsedStrictlyAndAmbiguousOnesRejected  (0.008s)
  PASS  optionalFieldsBecomeNullNotDefaults  (0.001s)
  PASS  syntheticDocumentsThatFit  (0.053s)
  PASS  xmlAtTheDepthLimitIsStillRead  (0.013s)
  PASS  veryDeepXmlIsRejectedInsteadOfExhaustingTheStack  (0.066s)
  PASS  ddlHasTypedColumnsJsonbAndPreservedOriginal  (0.005s)
  PASS  syntheticDocumentsThatDoNotFit  (0.042s)
  PASS  sameRecordFromXmlGivesTheSameTypedValues  (0.003s)
  PASS  everyReasonIsReportedNotJustTheFirst  (0.001s)
  PASS  digitsInAStringAreAcceptedOnlyWhenLossless  (0.003s)
  PASS  fieldsInsideNestedArraysAreResolved  (0.001s)
schemadiscovery.ProfilerTest: tests=18 failures=0 errors=0 skipped=0 time=0.357s
  PASS  withoutRecordRootsTheDraftCoversEveryFieldAndBooleansAreNotTypedAsText  (0.027s)
  PASS  rootShapesNamespacesAndRootSpecificFieldsAreReported  (0.011s)
  PASS  digitsThatCouldBeDatesAndLeadingZerosAreFlagged  (0.007s)
  PASS  pathThatOnlyEverHoldsEmptyArraysIsProfiledWithoutEvidence  (0.006s)
  PASS  inconsistentDatesAreCountedByFormatAndDayMonthOrder  (0.004s)
  PASS  proposedDecisionsAreConservative  (0.087s)
  PASS  repositoryCorpusProfile  (0.138s)
  PASS  syntheticCorpusProfileShowsTheDeliberateAmbiguity  (0.037s)
  PASS  draftNeverUsesAReservedFieldName  (0.002s)
  PASS  cleanSingleTypedFieldIsStructured  (0.001s)
  PASS  fileNameWithBackslashesIsReadAsItselfNotAsAPathOutsideTheCorpus(Path)  (0.008s)
  PASS  caseVariantsAndNeverValuedFields  (0.001s)
  PASS  valuesRepeatedInOnlySomeRecordsAreFlagged  (0.002s)
  PASS  committedSyntheticCorpusIsExactlyWhatTheGeneratorWrites  (0.008s)
  PASS  unparseableDocumentsAreReportedNotDropped  (0.002s)
  PASS  xmlAndJsonDifferencesAreExplicit  (0.001s)
  PASS  freeTextAndMixedContentAreUnstructured  (0.001s)
  PASS  reportsTypesPresenceCardinalityAndTypeConflictWithEvidence  (0.002s)
TOTAL tests=54 failed=0 skipped=0
```
<!-- END:test-cases -->

## What is not verified

- **No MarkLogic server was involved.** The corpora are files in this repository. Exporting from a live
  database, and document metadata that lives outside the document body (URIs, collections,
  permissions, properties), are not covered.
- **Scale.** The corpora are small and the profiler holds its counters in memory (distinct values per
  field are capped at 1,000). No performance or sizing claim is made.
- **The combined endpoint** joins OpenSearch hits to PostgreSQL by id and considers at most 1,000
  full-text hits per query; the response says when that cap was reached. It was only exercised below
  the cap.
- **Type inference is heuristic.** Four date styles are recognised (English month names only); free
  text is "six words or more". Other corpora will need the lists extended.
- **Decisions were reviewed by the author of this example**, not by an owner of the data.
  Synonymous fields across sources are only hinted at (`ROOT_SPECIFIC`); pairing them is a human decision.
- **Vocabularies are not reconciled**: organization types and legal forms from the two sources, and
  the letter case of `status`, are stored as written.
- **XML details** that have no JSON equivalent (comments, prefixes, attribute order, the position of
  inline elements inside mixed content) survive only in the preserved original.
- **Field names containing `/`** are not supported: paths use `/` as the separator, so such a JSON key
  is profiled as a nested path and cannot be addressed by a decision. Neither corpus has one.
- **Alternative source paths** in the data dictionary add up the presence of each path. When two
  alternatives occur in the same record (such records are rejected as `AMBIGUOUS_SOURCE`), the stated
  presence is too high. Neither corpus has such a record.
- **PostgreSQL and OpenSearch are not updated atomically.** The search index is rebuilt after the
  database commits. Until that finishes, or if it fails, search can return stale or no highlights
  for the new rows; loading again repairs it.
- **Changing decisions after a load** is not migrated: tables are created only if absent, so adding a
  typed column needs the tables dropped first.
- **Duplicates.** Byte-identical documents (the profile reports how many) are loaded as separate
  documents and counted separately in presence rates.
- **No security hardening.** The API has no authentication; OpenSearch runs with its security plugin
  disabled in the tests and the demo script.
- **Environment.** Built and tested on one machine with JDK 21 and a local Docker daemon; there is no
  CI job for this module.
