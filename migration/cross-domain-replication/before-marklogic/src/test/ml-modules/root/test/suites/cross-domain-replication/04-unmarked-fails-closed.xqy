xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A record with no marking or an unknown marking is withheld. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("04-unmarked-fails-closed")
