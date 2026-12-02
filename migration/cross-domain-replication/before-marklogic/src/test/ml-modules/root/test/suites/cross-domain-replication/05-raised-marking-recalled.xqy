xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Raising a record above the ceiling, or placing a hold on it, removes the copy that already crossed; lowering it again sends it back. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("05-raised-marking-recalled")
