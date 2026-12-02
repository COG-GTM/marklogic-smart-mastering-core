xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - runs one shared scenario file against the trigger.
 : The scenario JSON files live in migration/classification-rollup/scenarios and
 : are the same files the Java (JUnit + Testcontainers) tests read.
 :
 : Every put/delete runs in its own transaction, as separate writers would.
 : "parallel" steps are spawned on the task server and run concurrently.
 :)
module namespace runner = "http://example.org/synthetic/rollup/scenario-runner";

import module namespace test = "http://marklogic.com/test" at "/test/test-helper.xqy";
import module namespace rollup = "http://example.org/synthetic/rollup" at "/rollup/rollup-lib.xqy";

declare namespace rec = "http://example.org/synthetic/record";
declare namespace error = "http://marklogic.com/xdmp/error";

declare option xdmp:mapping "false";

declare variable $UPDATE := map:entry("update", "true") => map:with("isolation", "different-transaction");
declare variable $QUERY := map:entry("update", "false") => map:with("isolation", "different-transaction");

declare function runner:run($name as xs:string) as item()*
{
  let $scenario := xdmp:invoke-function(function() {
      fn:doc("/test/suites/classification-rollup/test-data/" || $name || ".json")
    }, map:entry("database", xdmp:modules-database()))
  return (
    runner:reset(),
    runner:run-steps($name, $scenario/steps, 1)
  )
};

declare function runner:reset() as empty-sequence()
{
  xdmp:invoke-function(function() {
    (: remove edges first so the delete trigger has nothing to recompute :)
    xdmp:collection-delete($rollup:EDGE-COLLECTION)
  }, $UPDATE),
  xdmp:invoke-function(function() {
    xdmp:collection-delete($rollup:COLLECTION)
  }, $UPDATE)
};

declare private function runner:run-steps($name as xs:string, $steps as node()*, $pos as xs:integer) as item()*
{
  if ($pos gt fn:count($steps)) then ()
  else
    let $step := $steps[$pos]
    let $label := $name || " step " || $pos || " (" || $step/op || ")"
    let $result := xdmp:eager(
      switch ($step/op)
        case "put" case "delete" return runner:write-step($label, $step)
        case "parallel" return runner:parallel($label, $step/steps)
        case "expect" return runner:expect($label, $step)
        default return test:fail("Unknown op in " || $label))
    return ($result, runner:run-steps($name, $steps, $pos + 1))
};

declare private function runner:record($step as node()) as element(rec:record)
{
  <rec:record>
    <rec:id>{fn:string($step/id)}</rec:id>
    {$step/parent[fn:not(. instance of null-node())] ! <rec:parent-id>{fn:string(.)}</rec:parent-id>}
    <rec:title>Synthetic record {fn:string($step/id)}</rec:title>
    <rec:marking>{fn:string($step/marking)}</rec:marking>
    {$step/clientRollup ! <rec:rollup-marking>{fn:string(.)}</rec:rollup-marking>}
  </rec:record>
};

(: the write itself, as an application writer would issue it :)
declare private function runner:apply($step as node()) as empty-sequence()
{
  let $uri := rollup:record-uri(fn:string($step/id))
  return
    if ($step/op = "delete") then xdmp:document-delete($uri)
    else xdmp:document-insert($uri, runner:record($step), xdmp:default-permissions(), $rollup:COLLECTION)
};

declare private function runner:write-step($label as xs:string, $step as node()) as item()*
{
  let $error :=
    try {
      xdmp:invoke-function(function() { runner:apply($step) }, $UPDATE)
    } catch ($e) {
      ($e//error:name[. ne ""], $e/error:code)[1]/fn:string()
    }
  return
    if (fn:exists($step/expectError))
    then test:assert-equal(fn:string($step/expectError), $error, $label || ": expected the write to be rejected")
    else test:assert-equal((), $error, $label || ": unexpected error")
};

declare private function runner:parallel($label as xs:string, $steps as node()*) as item()*
{
  let $futures :=
    for $step in $steps
    return xdmp:spawn-function(function() {
      runner:apply($step), "done"
    }, map:entry("update", "true") => map:with("result", fn:true()))
  (: touching the results waits for every spawned writer to commit :)
  return test:assert-equal(fn:count($steps), fn:count(xdmp:eager($futures ! fn:string(.))), $label || ": all writers committed")
};

declare private function runner:expect($label as xs:string, $step as node()) as item()*
{
  xdmp:invoke-function(function() {
    for $id in $step/rollup/node()
    let $record := fn:doc(rollup:record-uri(fn:string(fn:node-name($id))))/rec:record
    return test:assert-equal(fn:string($id), $record/rec:rollup-marking/fn:string(),
      $label || ": rollup-marking of " || fn:node-name($id)),
    for $id in $step/absent
    return test:assert-not-exists(fn:doc(rollup:record-uri($id)), $label || ": " || $id || " should not exist"),
    test:assert-equal((), rollup:violations(), $label || ": records whose rollup differs from a full recompute")
  }, $QUERY)
};
