xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Moving a subtree lowers the old ancestors and raises the new ones. :)
import module namespace runner = "http://example.org/synthetic/rollup/scenario-runner"
  at "/test/suites/classification-rollup/lib/scenario-runner.xqy";

runner:run("05-reparent-subtree")
