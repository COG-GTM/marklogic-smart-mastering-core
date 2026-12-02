xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - runs one shared scenario file against a real Flexible
 : Replication push from the domain A database to the domain B database.
 : The scenario JSON files live in migration/cross-domain-replication/scenarios
 : and are the same files the Java (JUnit + Testcontainers) tests read.
 :
 : Replication is asynchronous, so every "expect" step polls until it holds or
 : times out. While polling it also runs the stock push task, which in a real
 : deployment is a scheduled task that retries failed deliveries.
 :)
module namespace runner = "http://example.org/synthetic/xdr/scenario-runner";

import module namespace test = "http://marklogic.com/test" at "/test/test-helper.xqy";
import module namespace flexrep = "http://marklogic.com/xdmp/flexible-replication" at "/MarkLogic/flexrep.xqy";
import module namespace xdr = "http://example.org/synthetic/xdr" at "/xdr/xdr-lib.xqy";

declare namespace rec = "http://example.org/synthetic/record";

declare option xdmp:mapping "false";

declare variable $TARGET := "domain-b";
declare variable $TARGET-DB := "xdr-domain-b";
declare variable $LINK-STASH := "/xdr-test/apply-url.xml";
declare variable $TIMEOUT := xs:dayTimeDuration("PT60S");
declare variable $UPDATE := map:entry("update", "true") => map:with("isolation", "different-transaction");
declare variable $QUERY := map:entry("update", "false") => map:with("isolation", "different-transaction");

declare function runner:run($name as xs:string) as item()*
{
  let $scenario := xdmp:invoke-function(function() {
      fn:doc("/test/suites/cross-domain-replication/test-data/" || $name || ".json")
    }, map:entry("database", xdmp:modules-database()))
  return (
    runner:link(fn:true()),
    for $step at $pos in $scenario/steps
    let $label := $name || " step " || $pos || " (" || $step/op || ")"
    return xdmp:eager(
      switch ($step/op)
        case "put" case "delete" return xdmp:invoke-function(function() { runner:apply($step) }, $UPDATE)
        case "link" return runner:link(xs:boolean($step/up))
        case "expect" return runner:expect($label, $step)
        default return test:fail("Unknown op in " || $label))
  )
};

(: used by suite setup and teardown :)
declare function runner:reset() as empty-sequence()
{
  runner:link(fn:true()),
  xdmp:invoke-function(function() {
    xdmp:directory-delete("/records/"), xdmp:collection-delete($xdr:AUDIT-COLLECTION)
  }, $UPDATE),
  xdmp:sleep(1500),
  xdmp:invoke-function(function() { xdmp:directory-delete("/records/") },
    map:new(($UPDATE, map:entry("database", xdmp:database($TARGET-DB)))))
};

declare private function runner:apply($step as node()) as empty-sequence()
{
  let $id := fn:string($step/id)
  return
    if ($step/op = "delete") then xdmp:document-delete(xdr:record-uri($id))
    else xdmp:document-insert(xdr:record-uri($id),
      <rec:record>
        <rec:id>{$id}</rec:id>
        <rec:title>Synthetic record {$id}</rec:title>
        {$step/marking[fn:not(. instance of null-node())] ! <rec:marking>{fn:string(.)}</rec:marking>}
        {$step/hold[. = fn:true()] ! <rec:release-hold>true</rec:release-hold>}
        {$step/notes ! <rec:internal-notes>{fn:string(.)}</rec:internal-notes>}
      </rec:record>)
};

(:
 : Simulates the network link between the domains going down and coming back
 : by pointing the push target at a port nothing listens on, and back.
 :)
declare private function runner:link($up as xs:boolean) as empty-sequence()
{
  xdmp:invoke-function(function() {
    let $cfg := flexrep:configuration-get(flexrep:configuration-domain-ids()[1], fn:true())
    let $target-id := flexrep:configuration-target-get-id($cfg, $TARGET)
    let $stash := fn:doc($LINK-STASH)/url/fn:string()
    return
      if ($up and fn:exists($stash)) then (
        flexrep:configuration-insert(flexrep:configuration-target-set-urls($cfg, $target-id, $stash)),
        xdmp:document-delete($LINK-STASH)
      )
      else if (fn:not($up) and fn:empty($stash)) then
        let $url := flexrep:configuration-target-get-urls($cfg, $target-id)
        return (
          xdmp:document-insert($LINK-STASH, <url>{$url}</url>),
          flexrep:configuration-insert(flexrep:configuration-target-set-urls($cfg, $target-id,
            fn:replace($url, ":\d+/", ":8019/")))
        )
      else ()
  }, $UPDATE)
};

declare private function runner:on-target($id as xs:string) as element(rec:record)?
{
  xdmp:invoke-function(function() { fn:doc(xdr:record-uri($id))/rec:record },
    map:new(($QUERY, map:entry("database", xdmp:database($TARGET-DB)))))
};

declare private function runner:keys($object as node()?) as xs:string*
{
  $object/node() ! fn:string(fn:node-name(.))
};

(: what does not hold yet, as readable messages; empty when the step is satisfied :)
declare private function runner:mismatches($step as node()) as xs:string*
{
  let $target-id := flexrep:configuration-target-get-id(
    flexrep:configuration-get(flexrep:configuration-domain-ids()[1], fn:true()), $TARGET)
  return (
    for $entry in $step/onTarget/node()
    let $id := fn:string(fn:node-name($entry))
    let $copy := runner:on-target($id)
    return
      if (fn:empty($copy)) then $id || " is not in domain B"
      else if (fn:not($copy/rec:marking = $entry/marking)) then $id || " in domain B has marking " || $copy/rec:marking
      else if (fn:exists($copy//*[fn:local-name(.) = "internal-notes"] | $copy//@internal-notes)) then $id || " crossed with its internal notes"
      else (),
    for $id in $step/absentOnTarget
    where fn:exists(runner:on-target($id))
    return $id || " is in domain B",
    for $entry in $step/lastAudit/node()
    let $id := fn:string(fn:node-name($entry))
    let $last := xdr:last-audit(xdr:record-uri($id), $TARGET)
    where fn:not($last/xdr:outcome = $entry/outcome and $last/xdr:rule = $entry/rule)
    return $id || " last audit entry is " || $last/xdr:outcome || "/" || $last/xdr:rule,
    for $entry in $step/lastAuditOutcomeIn/node()
    let $id := fn:string(fn:node-name($entry))
    let $last := xdr:last-audit(xdr:record-uri($id), $TARGET)
    where fn:not($last/xdr:outcome = $entry/node())
    return $id || " last audit entry is " || $last/xdr:outcome,
    for $entry in $step/auditAtLeast/node()
    let $id := fn:string(fn:node-name($entry))
    let $count := fn:count(xdr:audit-trail(xdr:record-uri($id), $TARGET))
    where $count lt xs:integer($entry)
    return $id || " has " || $count || " audit entries",
    for $id in $step/neverReleased
    where xdr:audit-trail(xdr:record-uri($id), $TARGET)/xdr:outcome = "RELEASED"
    return $id || " was released",
    for $entry in ($step/delivery/node(), $step/attemptsAtLeast/node())
    let $id := fn:string(fn:node-name($entry))
    let $status := flexrep:document-status(flexrep:configuration-domain-ids()[1], xdr:record-uri($id))
      //flexrep:document-target-status[flexrep:target-id = $target-id]
    let $state := if (fn:exists($status/flexrep:last-error)) then "retrying"
      else if (fn:exists($status/flexrep:last-success)) then "delivered" else "pending"
    return
      if ($entry/.. is $step/delivery) then
        if ($state eq fn:string($entry)) then () else $id || " delivery is " || $state
      else if (xs:integer(($status/flexrep:tries, 0)[1]) ge xs:integer($entry)) then ()
      else $id || " has had " || ($status/flexrep:tries, 0)[1] || " delivery attempts"
  )
};

declare private function runner:expect($label as xs:string, $step as node()) as item()*
{
  (: fn:current-dateTime() is fixed for the whole request, xdmp:elapsed-time() is not :)
  let $deadline := xdmp:elapsed-time() + $TIMEOUT
  return runner:poll($label, $step, $deadline)
};

declare private function runner:poll($label as xs:string, $step as node(), $deadline as xs:dayTimeDuration) as item()*
{
  let $mismatches := xdmp:invoke-function(function() { runner:mismatches($step) }, $QUERY)
  return
    if (fn:empty($mismatches)) then test:success()
    else if (xdmp:elapsed-time() gt $deadline)
    then test:fail($label || ": " || fn:string-join($mismatches, "; "))
    else (
      xdmp:sleep(300),
      (: stands in for the scheduled push task that retries failed deliveries :)
      xdmp:invoke("/MarkLogic/flexrep/tasks/push-local-forests.xqy", (), $UPDATE),
      runner:poll($label, $step, $deadline)
    )
};
