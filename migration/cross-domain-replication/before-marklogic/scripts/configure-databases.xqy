xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - adds the range indexes and word positions Flexible
 : Replication needs (to find documents that are due for a retry) to both
 : databases. Re-runnable.
 :)
import module namespace admin = "http://marklogic.com/xdmp/admin" at "/MarkLogic/admin.xqy";
import module namespace flexrep = "http://marklogic.com/xdmp/flexible-replication" at "/MarkLogic/flexrep.xqy";

let $config := fn:fold-left(
  function($config, $db) {
    if (flexrep:database-needs-configuration($config, xdmp:database($db)))
    then flexrep:configure-database($config, xdmp:database($db))
    else $config
  },
  admin:get-configuration(),
  ("xdr-domain-a", "xdr-domain-b"))
return (admin:save-configuration($config), "databases configured")
