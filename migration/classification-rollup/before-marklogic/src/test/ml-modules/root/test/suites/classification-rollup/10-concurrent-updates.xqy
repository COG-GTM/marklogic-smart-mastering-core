xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Sixteen writers add children under one parent at the same time, then change and remove them at the same time; no update is lost. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("10-concurrent-updates")
