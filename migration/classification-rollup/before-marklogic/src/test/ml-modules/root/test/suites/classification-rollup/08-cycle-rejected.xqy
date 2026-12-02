xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A write that would make a record its own ancestor is rejected and changes nothing. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("08-cycle-rejected")
