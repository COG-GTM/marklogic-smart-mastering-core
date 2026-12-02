xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A record raised above the ceiling while its delivery is still being retried must not arrive in its earlier, releasable form. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("08-raised-during-outage")
