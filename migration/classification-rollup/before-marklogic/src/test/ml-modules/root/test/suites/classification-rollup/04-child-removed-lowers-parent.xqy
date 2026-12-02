xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Removing the highest child lowers every ancestor; removing all children leaves the parent at its own marking. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("04-child-removed-lowers-parent")
