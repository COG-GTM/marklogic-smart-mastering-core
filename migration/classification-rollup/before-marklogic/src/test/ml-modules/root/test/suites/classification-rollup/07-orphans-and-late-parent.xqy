xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Children written before their parent are picked up when the parent arrives; deleting a middle record leaves its children as top-level records. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("07-orphans-and-late-parent")
