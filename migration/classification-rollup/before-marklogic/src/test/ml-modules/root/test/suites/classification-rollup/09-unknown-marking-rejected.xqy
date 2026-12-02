xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A marking outside LEVEL-1..LEVEL-4 is rejected and changes nothing. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("09-unknown-marking-rejected")
