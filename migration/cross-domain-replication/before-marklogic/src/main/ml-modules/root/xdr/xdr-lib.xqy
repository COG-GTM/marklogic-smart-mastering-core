xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - release rules and audit trail for cross-domain replication.
 :
 : Markings are made up: LEVEL-1 (lowest) .. LEVEL-4 (highest). A record may
 : cross to a target only if every rule below allows it; anything unexpected
 : (no policy, no marking, unknown marking) is withheld.
 :)
module namespace xdr = "http://example.org/synthetic/xdr";

declare namespace rec = "http://example.org/synthetic/record";

declare option xdmp:mapping "false";

declare variable $AUDIT-COLLECTION := "xdr-audit";
declare variable $LEVELS := ("LEVEL-1", "LEVEL-2", "LEVEL-3", "LEVEL-4");

declare function xdr:record-uri($id as xs:string) as xs:string
{
  "/records/" || $id || ".xml"
};

declare function xdr:policy($target-name as xs:string) as element(xdr:policy)?
{
  fn:doc("/xdr/policy/" || $target-name || ".xml")/xdr:policy
};

(:
 : The decision for one record and one target, as
 : <xdr:decision><xdr:outcome>RELEASED|WITHHELD</xdr:outcome><xdr:rule>...</xdr:rule></xdr:decision>
 :)
declare function xdr:decide($record as element(rec:record)?, $policy as element(xdr:policy)?) as element(xdr:decision)
{
  let $marking := fn:index-of($LEVELS, fn:string($record/rec:marking))
  let $ceiling := fn:index-of($LEVELS, fn:string($policy/xdr:ceiling))
  let $rule :=
    if (fn:empty($policy) or fn:empty($ceiling)) then "no-policy"
    else if (fn:empty($record)) then "not-a-record"
    else if (fn:empty($marking)) then "unmarked"
    (: anything but an explicit "false" is a hold :)
    else if (fn:exists($record/rec:release-hold[fn:not(fn:normalize-space(.) = "false")])) then "release-hold"
    else if ($marking gt $ceiling) then "above-ceiling"
    else ()
  return
    <xdr:decision>
      <xdr:outcome>{if (fn:empty($rule)) then "RELEASED" else "WITHHELD"}</xdr:outcome>
      <xdr:rule>{($rule, "at-or-below-ceiling")[1]}</xdr:rule>
    </xdr:decision>
};

(: the copy that crosses: fields named by the policy are removed :)
declare function xdr:redact($doc as document-node(), $policy as element(xdr:policy)) as document-node()
{
  document { $doc/node() ! xdr:strip(., $policy/xdr:redact/fn:string()) }
};

(: removes the named elements and attributes at any depth :)
declare private function xdr:strip($node as node(), $names as xs:string*) as node()?
{
  typeswitch ($node)
    case element() return
      if (fn:local-name($node) = $names) then ()
      else element { fn:node-name($node) } {
        $node/@*[fn:not(fn:local-name(.) = $names)],
        $node/node() ! xdr:strip(., $names)
      }
    default return $node
};

(: last decision recorded for this document and target :)
declare function xdr:audit-trail($uri as xs:string, $target-name as xs:string) as element(xdr:audit)*
{
  for $a in fn:collection($AUDIT-COLLECTION)/xdr:audit[xdr:uri = $uri][xdr:target = $target-name]
  order by xs:dateTime($a/xdr:at) ascending
  return $a
};

declare function xdr:last-audit($uri as xs:string, $target-name as xs:string) as element(xdr:audit)?
{
  xdr:audit-trail($uri, $target-name)[fn:last()]
};

(:
 : Has this record ever been released to the target? Once it has, every later
 : evaluation that withholds it also sends a delete. The filter cannot know
 : whether an earlier delete was delivered (the link may have been down), and a
 : repeated delete is harmless, so it does not try to remember.
 :)
declare function xdr:ever-released($uri as xs:string, $target-name as xs:string) as xs:boolean
{
  xdr:audit-trail($uri, $target-name)/xdr:outcome = "RELEASED"
};

(:
 : Append one audit entry. One entry is written per evaluation, so a push that
 : is retried shows up as repeated entries (the rules are evaluated again on
 : every attempt because the record may have changed in between). It is written
 : in its own transaction so it is kept even when the push that follows fails.
 :)
declare function xdr:audit(
  $uri as xs:string,
  $target-name as xs:string,
  $outcome as xs:string,
  $rule as xs:string,
  $marking as xs:string?
) as empty-sequence()
{
  xdmp:invoke-function(function() {
    xdmp:document-insert(
      "/xdr/audit/" || $target-name || "/" || xdmp:random() || ".xml",
      <xdr:audit>
        <xdr:uri>{$uri}</xdr:uri>
        <xdr:target>{$target-name}</xdr:target>
        <xdr:outcome>{$outcome}</xdr:outcome>
        <xdr:rule>{$rule}</xdr:rule>
        <xdr:marking>{$marking}</xdr:marking>
        <xdr:at>{fn:current-dateTime()}</xdr:at>
        <xdr:by>{xdmp:get-current-user()}</xdr:by>
      </xdr:audit>,
      xdmp:default-permissions(), $AUDIT-COLLECTION)
  }, map:entry("update", "true") => map:with("isolation", "different-transaction"))
};
