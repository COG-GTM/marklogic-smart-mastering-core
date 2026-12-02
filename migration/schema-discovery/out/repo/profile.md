# Profile of corpus `repo`

The repository's own sample and test documents (not synthetic, not edited): the MarkLogic unit-test fixtures under src/test and the example data under examples/.

## Collection `person`

- Documents read: 82 {JSON=26, XML=56}
- Documents whose bytes repeat an earlier document: 21
- Records profiled: 59 {JSON=13, XML=46}
- Documents not profiled: 23
- Record roots: `/envelope/instance/MDM/Person/PersonType`, `/MDM/Person/PersonType`
- Leaf fields by classification: {structured=18, semi-structured=33, unstructured=0}
- Ambiguities by code: {DIGITS_OR_DATE=2, MULTI_VALUED=7, NAMESPACE_VARIANT=29, NEVER_VALUED=3, NULLABLE=3, OPTIONAL=81, ROOT_SPECIFIC=4, TYPE_CONFLICT=7, XML_VS_JSON=40}

### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/MDM` | XML | 14 | `examples/dhf-flow/data/Persons/CRM/Person/6986792174.xml` |
| `/envelope` | XML | 41 | `src/test/ml-modules/root/test/suites/auditing/test-data/doc1.xml` |
| `/envelope` | JSON | 24 | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/doc1.json` |
| `(empty)` | JSON | 2 | `src/test/ml-modules/root/test/suites/customizing-collections/test-data/no-match.json` |
| `/blah` | XML | 1 | `src/test/ml-modules/root/test/suites/matching/test-data/no-match.xml` |

### Documents not profiled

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

### Fields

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

### Ambiguities with evidence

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

## Collection `organization`

- Documents read: 40 {JSON=40}
- Documents whose bytes repeat an earlier document: 0
- Records profiled: 40 {JSON=40}
- Documents not profiled: 0
- Record roots: `/organization`, `/org`
- Leaf fields by classification: {structured=7, semi-structured=2, unstructured=3}
- Ambiguities by code: {OPTIONAL=15, ROOT_SPECIFIC=13}

### Root shapes

| Document starts with | Format | Documents | Example |
|---|---|---:|---|
| `/organization` | JSON | 20 | `examples/dhf-flow/data/Organizations/Source1/org1.json` |
| `/org` | JSON | 20 | `examples/dhf-flow/data/Organizations/Source2/orgA.json` |

### Fields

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

### Ambiguities with evidence

WARN means a decision is needed before the field can be typed; INFO is worth knowing. Every WARN is listed, and every INFO that has evidence; OPTIONAL, ROOT_SPECIFIC and NAMESPACE_VARIANT are in the Fields table (and in full in profile.json). A path that exists in only one format is listed once, at its topmost element.

| Field path | Code | Severity | What was observed | Evidence (document: value) |
|---|---|---|---|---|

