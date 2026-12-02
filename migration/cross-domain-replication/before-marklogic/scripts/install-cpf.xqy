xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - run against the triggers database of domain A.
 : Creates the content processing domain that Flexible Replication hangs off:
 : every document under /records/ is in scope. Re-runnable. Three statements,
 : because each step can only refer to what the previous one has committed.
 :)
import module namespace p = "http://marklogic.com/cpf/pipelines" at "/MarkLogic/cpf/pipelines.xqy";

for $file in ("Installer/cpf/status-pipeline.xml", "Installer/flexrep/flexrep-pipeline.xml")
let $pipeline := xdmp:document-get(xdmp:install-directory() || "/" || $file)/p:pipeline
where fn:empty(fn:collection(p:collection())/p:pipeline[p:pipeline-name = $pipeline/p:pipeline-name])
return p:insert($pipeline)
;

xquery version "1.0-ml";

import module namespace dom = "http://marklogic.com/cpf/domains" at "/MarkLogic/cpf/domains.xqy";
import module namespace p = "http://marklogic.com/cpf/pipelines" at "/MarkLogic/cpf/pipelines.xqy";

declare variable $DOMAIN := "xdr-records";

if (fn:exists(fn:collection(dom:collection())/dom:domain[dom:domain-name = $DOMAIN])) then "domain exists"
else (
  dom:create($DOMAIN, "Synthetic records that may be replicated to domain B",
    dom:domain-scope("directory", "/records/", "infinity"),
    dom:evaluation-context(xdmp:database("xdr-modules"), "/"),
    (p:get("Status Change Handling"), p:get("Flexible Replication")) ! xs:unsignedLong(p:pipeline-id), ()),
  "domain created"
)
;

xquery version "1.0-ml";

import module namespace dom = "http://marklogic.com/cpf/domains" at "/MarkLogic/cpf/domains.xqy";

if (fn:exists(try { dom:configuration-get() } catch ($e) { () })) then ()
else dom:configuration-create(xdmp:get-current-user(),
  dom:evaluation-context(xdmp:database("xdr-modules"), "/"),
  fn:data(dom:get("xdr-records")/dom:domain-id), ())
