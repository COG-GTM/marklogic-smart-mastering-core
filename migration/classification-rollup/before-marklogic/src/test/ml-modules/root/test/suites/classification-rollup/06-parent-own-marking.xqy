xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. The parent's own marking counts, and a rollup value supplied by the writer is ignored. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("06-parent-own-marking")
