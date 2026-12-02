xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Records at or below the ceiling of the target (LEVEL-2) cross to domain B, without the field the policy redacts. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("01-at-or-below-ceiling-crosses")
