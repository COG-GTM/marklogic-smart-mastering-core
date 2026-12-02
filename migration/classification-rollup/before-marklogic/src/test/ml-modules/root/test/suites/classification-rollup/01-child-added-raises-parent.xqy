xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A parent takes the highest marking of the records under it as children are added. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("01-child-added-raises-parent")
