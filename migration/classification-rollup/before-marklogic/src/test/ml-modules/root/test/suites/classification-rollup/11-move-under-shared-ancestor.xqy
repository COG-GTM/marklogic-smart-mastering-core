xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Moving the highest record between two branches leaves their shared ancestors unchanged. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("11-move-under-shared-ancestor")
