xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. A record with a release hold must never cross, whatever its marking and however often it changes. :)
import module namespace runner = "http://example.org/synthetic/xdr/scenario-runner"
  at "/test/suites/cross-domain-replication/lib/scenario-runner.xqy";

runner:run("03-release-hold-never-crosses")
