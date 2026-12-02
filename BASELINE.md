# Test baseline

Results of the existing marklogic-unit-test suites in `src/test/ml-modules/root/test/suites`, run unmodified
against MarkLogic in Docker. No test, expected result or module under `src/main` was changed to produce these
numbers.

## How to reproduce

Requires Docker and JDK 17 or later (ml-gradle 6 needs Java 17).

```
docker compose up -d --wait
./gradlew mlDeploy
./gradlew mlUnitTest
python3 .github/scripts/summarize-test-results.py
```

The `Baseline tests` GitHub Actions workflow runs the same commands. To run against another MarkLogic version,
remove the existing container and its database volume with `docker compose down -v`, then set `MARKLOGIC_IMAGE`,
for example `MARKLOGIC_IMAGE=progressofficial/marklogic-db:latest-11 docker compose up -d --wait`.

## Environment of the recorded run

| | |
| --- | --- |
| Date | 2026-12-02 |
| MarkLogic | 12.1.0 (`progressofficial/marklogic-db:12.1.0-ubi-rootless-2.3.1`, digest `sha256:a245dd0bca1b...`, fresh container) |
| Gradle | 8.14.3 (wrapper) |
| JDK | OpenJDK 17 |
| ml-gradle | 6.2.0 |
| marklogic-unit-test (modules and client) | 2.0.0 |

## Results on MarkLogic 12.1.0

107 tests in 19 suites: 96 passed, 11 failed. A second run on the same deployment gave the same result.

| Suite | Tests | Passed | Failed |
| --- | ---: | ---: | ---: |
| auditing | 5 | 5 | 0 |
| customizing-collections | 6 | 6 | 0 |
| double-metaphone | 1 | 1 | 0 |
| end-to-end | 1 | 1 | 0 |
| entity-services | 1 | 1 | 0 |
| large-match-and-merge | 1 | 0 | 1 |
| match-and-merge | 7 | 4 | 3 |
| matching-json | 13 | 11 | 2 |
| matching | 14 | 12 | 2 |
| merge-double-notify | 1 | 1 | 0 |
| merge-notify | 1 | 0 | 1 |
| merging-json | 17 | 15 | 2 |
| merging-xml-non-person | 5 | 5 | 0 |
| merging-xml | 18 | 18 | 0 |
| notifications | 8 | 8 | 0 |
| sorting | 1 | 1 | 0 |
| survivorship | 4 | 4 | 0 |
| target-entity | 2 | 2 | 0 |
| zip-match | 1 | 1 | 0 |
| **Total (19 suites)** | **107** | **96** | **11** |

### Failing tests on MarkLogic 12.1.0

| Suite | Test | Reported failure |
| --- | --- | --- |
| large-match-and-merge | process-match-and-merge.xqy | expected: xs:unsignedLong("84") actual: 10 |
| match-and-merge | duplicate-match.xqy | expected: 2 actual: xs:unsignedLong("1") |
| match-and-merge | duplicate-no-filter.xqy | expected: 2 actual: xs:unsignedLong("1") |
| match-and-merge | process-match-and-merge.xqy | expected: ("/source/2/doc2.xml", "/source/3/doc3.xml") actual: ("/source/1/doc1.xml", "/source/2/doc2.xml", "/source/3/doc3.xml") |
| matching | find-document-matches-by-options-name.xqy | expected: uri="/source/3/doc3.xml" actual: uri="/source/1/doc1.xml", uri="/source/3/doc3.xml" |
| matching | include-matches.xqy | expected: uri="/source/3/doc3.xml" actual: uri="/source/1/doc1.xml", uri="/source/3/doc3.xml" |
| matching-json | find-document-matches-by-options-name.xqy | expected: uri="/source/3/doc3.json" actual: uri="/source/1/doc1.json", uri="/source/3/doc3.json" |
| matching-json | include-matches.xqy | expected: "/source/1/doc1.json:145" actual: "/source/1/doc1.json:70" |
| merge-notify | merge-and-notify.xqy | expected: fn:QName("http://marklogic.com/smart-mastering","notification") actual: () |
| merging-json | build-final-properties.xqy | Condition was not true. |
| merging-json | get-raw-values.xqy | expected: text{"shallow value 1"} actual: fn:doc("/source/1/doc1.json")/envelope/headers/text("shallow") |

The root cause of each failure has not been investigated. They are recorded as-is.

## Same build on older MarkLogic versions

The identical build and tests were also run on fresh containers of two older MarkLogic versions:

| MarkLogic | Image tag | Tests | Passed | Failed |
| --- | --- | ---: | ---: | ---: |
| 10.0-11.1 | `progressofficial/marklogic-db:latest-10.0` | 107 | 107 | 0 |
| 11.3.7 | `progressofficial/marklogic-db:latest-11` | 107 | 107 | 0 |
| 12.1.0 | `progressofficial/marklogic-db:12.1.0-ubi-rootless-2.3.1` | 107 | 96 | 11 |

So the 11 failures appear only on MarkLogic 12.1.0; the build tooling and the test-helper namespace rewrite
described below are the same in all three runs.

## What differs from the original build

- Gradle 4.10.3 to 8.14.3, ml-gradle 3.13.0 to 6.2.0, marklogic-unit-test 0.12.0 to 2.0.0. All dependencies now
  resolve from Maven Central and the Gradle Plugin Portal; the JCenter and Bintray repositories are gone.
- The `com.jfrog.bintray` plugin and the `bintrayUpload` configuration were removed because Bintray no longer exists.
  `publishToMavenLocal` still works.
- marklogic-unit-test 0.12.0 was only published to Bintray. Every version on Maven Central declares the test helper
  module in the namespace `http://marklogic.com/test`, while the tests import it as
  `http://marklogic.com/roxy/test-helper`. To leave the tests untouched, the `prepareTestModules` task copies
  `src/test/ml-modules` to `build/test-ml-modules` and rewrites that one namespace string in the copy;
  `mlModulePaths` deploys the copy. Without this rewrite every test fails to compile with `XDMP-IMPMODNS`.
- `createHttpCredentials` now runs when the task executes instead of at configuration time, so tasks that do not
  need MarkLogic (for example `./gradlew wrapper`) no longer require a running server.
