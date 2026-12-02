xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - pre-commit trigger module for the "record" collection.
 : Runs inside the writer's transaction, so a failed rollup aborts the write.
 :)
import module namespace trgr = "http://marklogic.com/xdmp/triggers" at "/MarkLogic/triggers.xqy";
import module namespace rollup = "http://example.org/synthetic/rollup" at "/rollup/rollup-lib.xqy";

declare variable $trgr:uri as xs:string external;
declare variable $trgr:trigger as node() external;

if ($trgr:trigger//trgr:update-kind = "delete")
then rollup:on-delete($trgr:uri)
else rollup:on-upsert($trgr:uri)
