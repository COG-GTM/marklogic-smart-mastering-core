xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Raising a child raises the parent; lowering it lowers the parent only as far as the other children allow. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("03-child-changed")
