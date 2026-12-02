xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE - leave the content database empty after the suite. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:reset()
