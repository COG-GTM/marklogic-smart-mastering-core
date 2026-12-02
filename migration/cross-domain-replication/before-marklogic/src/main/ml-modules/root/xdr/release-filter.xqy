xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - Flexible Replication filter module for a cross-domain push.
 :
 : Flexible Replication invokes this once per document and target, on the first
 : attempt and on every retry. Returning ($flexrep:update, document) sends the
 : document, returning a flexrep:delete removes it from the target, and
 : returning nothing sends nothing.
 :
 :   RELEASED  the record may cross; a redacted copy is sent
 :   WITHHELD  the record may not cross and was never sent; nothing is sent
 :   RECALLED  the record crossed earlier and may no longer be there (its
 :             marking was raised, a hold was set, or it was deleted in
 :             domain A); a delete is sent
 :)
import module namespace xdr = "http://example.org/synthetic/xdr" at "/xdr/xdr-lib.xqy";

declare namespace flexrep = "http://marklogic.com/xdmp/flexible-replication";
declare namespace doc = "xdmp:document-load";
declare namespace rec = "http://example.org/synthetic/record";

declare variable $flexrep:uri as xs:string external;
declare variable $flexrep:target as element(flexrep:target) external;
declare variable $flexrep:update as element() external;
declare variable $flexrep:doc as document-node() external;

declare function local:delete() as element(flexrep:delete)
{
  typeswitch ($flexrep:update)
    case element(flexrep:delete) return $flexrep:update
    default return
      <flexrep:delete>
        {$flexrep:update/doc:uri}
        {$flexrep:update/flexrep:last-updated}
      </flexrep:delete>
};

let $target-name := fn:string($flexrep:target/flexrep:target-name)
let $policy := xdr:policy($target-name)
let $record := $flexrep:doc/rec:record
let $marking := $record/rec:marking/fn:string()
let $on-target := xdr:ever-released($flexrep:uri, $target-name)
return
  if ($flexrep:update instance of element(flexrep:delete)) then
    if ($on-target)
    then (xdr:audit($flexrep:uri, $target-name, "RECALLED", "deleted-at-source", ()), $flexrep:update)
    else ()
  else
    let $decision := xdr:decide($record, $policy)
    return
      if ($decision/xdr:outcome = "RELEASED") then (
        xdr:audit($flexrep:uri, $target-name, "RELEASED", $decision/xdr:rule, $marking),
        $flexrep:update,
        xdr:redact($flexrep:doc, $policy)
      )
      else if ($on-target) then (
        xdr:audit($flexrep:uri, $target-name, "RECALLED", $decision/xdr:rule, $marking),
        local:delete()
      )
      else
        xdr:audit($flexrep:uri, $target-name, "WITHHELD", $decision/xdr:rule, $marking)
