xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - run against the triggers database. Re-runnable: the first
 : statement removes the triggers if present, the second (a separate transaction)
 : creates them.
 :)
import module namespace trgr = "http://marklogic.com/xdmp/triggers" at "/MarkLogic/triggers.xqy";

for $kind in ("create", "modify", "delete")
return try { trgr:remove-trigger("classification-rollup-" || $kind) } catch ($e) { () }
;

xquery version "1.0-ml";
import module namespace trgr = "http://marklogic.com/xdmp/triggers" at "/MarkLogic/triggers.xqy";

for $kind in ("create", "modify", "delete")
let $name := "classification-rollup-" || $kind
return (
  trgr:create-trigger(
    $name,
    "Keeps rollup-marking at the highest marking in the subtree (synthetic example)",
    trgr:trigger-data-event(
      trgr:collection-scope("record"),
      trgr:document-content($kind),
      trgr:pre-commit()),
    trgr:trigger-module(xdmp:database("rollup-modules"), "/", "/rollup/rollup-trigger.xqy"),
    fn:true(),
    xdmp:default-permissions(),
    fn:false()) ! $name
)
