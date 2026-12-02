xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - run against the domain A database.
 : Configures a push target "domain-b" whose documents all pass through the
 : release filter, and stores the per-target release policy. Re-runnable.
 :)
import module namespace flexrep = "http://marklogic.com/xdmp/flexible-replication" at "/MarkLogic/flexrep.xqy";
import module namespace dom = "http://marklogic.com/cpf/domains" at "/MarkLogic/cpf/domains.xqy";

declare namespace xdr = "http://example.org/synthetic/xdr";

declare variable $apply-url as xs:string external;
declare variable $push-user as xs:string external;
declare variable $push-password as xs:string external;

let $domain-id := xdmp:invoke-function(
  function() { fn:data(dom:get("xdr-records")/dom:domain-id) },
  map:entry("database", xdmp:triggers-database()))
let $existing := try { flexrep:configuration-get($domain-id, fn:true()) } catch ($e) { () }
let $base := if (fn:exists($existing))
  then flexrep:target-delete($existing, flexrep:configuration-target-get-id($existing, "domain-b"))
  else flexrep:configuration-create($domain-id)
let $cfg := flexrep:target-create(
  $base,
  "domain-b",
  $apply-url,
  1,          (: first retry after 1 s, doubling on every failure ... :)
  300,        (: ... and once the next delay would exceed this, the document is no longer retried :)
  10,
  fn:true(),
  <flexrep:http-options>
    <authentication xmlns="xdmp:http" method="digest">
      <username>{$push-user}</username>
      <password>{$push-password}</password>
    </authentication>
  </flexrep:http-options>,
  fn:false(),
  "/xdr/release-filter.xqy",
  ())
return (
  flexrep:configuration-insert($cfg),
  (: release policy per target; a target with no policy receives nothing :)
  xdmp:document-insert("/xdr/policy/domain-b.xml",
    <xdr:policy>
      <xdr:target>domain-b</xdr:target>
      <xdr:ceiling>LEVEL-2</xdr:ceiling>
      <xdr:redact>internal-notes</xdr:redact>
    </xdr:policy>),
  "replication configured"
)
