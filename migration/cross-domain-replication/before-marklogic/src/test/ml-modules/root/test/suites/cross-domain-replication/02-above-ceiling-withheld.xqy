xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Records above the ceiling stay in domain A; the decision is audited. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("02-above-ceiling-withheld")
