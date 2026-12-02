xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. While the link to domain B is down nothing arrives and the delivery is retried; when the link returns the record arrives exactly as it would have. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("07-retry-after-outage")
