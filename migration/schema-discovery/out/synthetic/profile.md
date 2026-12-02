# Profile of corpus `synthetic` (SYNTHETIC)

SYNTHETIC. Invented equipment-incident reports written by SyntheticCorpusGenerator with deliberate ambiguity: mixed date formats, numbers stored as text, names in three shapes, scalar-or-array fields, XML mixed content and free-text narrative. No real data.

## Collection `incident`

- Documents read: 52 {JSON=26, XML=26}
- Documents whose bytes repeat an earlier document: 0
- Records profiled: 49 {JSON=25, XML=24}
- Documents not profiled: 3
- Record roots: `/incident`
- Leaf fields by classification: {structured=6, semi-structured=24, unstructured=4}
- Ambiguities by code: {CASE_VARIANTS=1, DATE_FORMAT_CONFLICT=1, DAY_MONTH_ORDER=1, MIXED_CONTENT=1, MULTI_VALUED=5, NULLABLE=1, OPTIONAL=37, REPRESENTATION_CONFLICT=1, SCALAR_VS_ARRAY=3, TYPE_CONFLICT=8, XML_VS_JSON=27}

### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/incident` | JSON | 25 | `documents/incident-0001.json` |
| `/incident` | XML | 24 | `documents/incident-0002.xml` |
| `/memo` | XML | 1 | `documents/incident-9003-wrong-root.xml` |

### Documents not profiled

| Document | Reason | Detail |
|---|---|---|
| `documents/incident-9001-malformed.xml` | PARSE_ERROR | XML: line 5: The element type "narrative" must be terminated by the matching end-tag "</narrative>". |
| `documents/incident-9002-truncated.json` | PARSE_ERROR | JSON: Unexpected end-of-input in VALUE_STRING |
| `documents/incident-9003-wrong-root.xml` | NO_RECORD_ROOT | none of [/incident] exists; document starts with /memo |

### Fields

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

### Ambiguities with evidence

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

