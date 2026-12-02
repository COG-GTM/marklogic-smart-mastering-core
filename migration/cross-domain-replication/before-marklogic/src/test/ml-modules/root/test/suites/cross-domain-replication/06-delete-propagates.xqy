xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. Deleting a record that crossed deletes the copy; deleting one that never crossed sends nothing. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("06-delete-propagates")
