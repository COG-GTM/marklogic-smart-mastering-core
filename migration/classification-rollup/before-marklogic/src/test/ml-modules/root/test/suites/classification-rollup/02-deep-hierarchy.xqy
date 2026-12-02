xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A change at the bottom of a ten-level chain reaches the top-level record; a side branch is not affected. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("02-deep-hierarchy")
