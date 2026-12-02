xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A delete made while the link is down is retried until the copy in domain B is gone. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("09-deleted-during-outage")
