xquery version "1.0-ml";

(:
 : SYNTHETIC EXAMPLE - classification rollup, "before" (MarkLogic) side.
 :
 : Every record carries its own marking. A record's rollup-marking must always
 : be the highest marking found on the record itself or anywhere beneath it.
 : The markings LEVEL-1..LEVEL-4 are made up for this example.
 :
 : Record document (URI /records/{id}.xml, collection "record"):
 :   <record xmlns="http://example.org/synthetic/record">
 :     <id>R-2</id>
 :     <parent-id>R-1</parent-id>          (absent for a top-level record)
 :     <marking>LEVEL-2</marking>          (set by the writer)
 :     <rollup-marking>LEVEL-3</rollup-marking>  (owned by the trigger)
 :   </record>
 :
 : A pre-commit trigger cannot see the previous version of a document, and on
 : delete the document is already gone. The trigger therefore keeps one small
 : "edge" document per record that remembers which parent the record was last
 : rolled up into, so the old parent can be recomputed on delete or re-parent.
 :)
module namespace rollup = "http://example.org/synthetic/rollup";

declare namespace rec = "http://example.org/synthetic/record";

declare option xdmp:mapping "false";

declare variable $COLLECTION := "record";
declare variable $EDGE-COLLECTION := "rollup-edge";
(: lowest to highest :)
declare variable $LEVELS := ("LEVEL-1", "LEVEL-2", "LEVEL-3", "LEVEL-4");

declare function rollup:record-uri($id as xs:string) as xs:string
{
  "/records/" || $id || ".xml"
};

declare function rollup:edge-uri($record-uri as xs:string) as xs:string
{
  "/rollup-edges" || $record-uri
};

declare function rollup:rank($marking as xs:string?) as xs:integer
{
  let $rank := fn:index-of($LEVELS, $marking)
  return
    if (fn:exists($rank)) then $rank
    else fn:error(xs:QName("ROLLUP-BADMARKING"), "Unknown marking: " || $marking)
};

declare function rollup:highest($markings as xs:string*) as xs:string
{
  $LEVELS[fn:max($markings ! rollup:rank(.))]
};

declare function rollup:children($id as xs:string) as element(rec:record)*
{
  cts:search(fn:collection($COLLECTION)/rec:record,
    cts:element-value-query(xs:QName("rec:parent-id"), $id, "exact"))
};

(:
 : Called by the trigger for a created or modified record.
 :)
declare function rollup:on-upsert($uri as xs:string) as empty-sequence()
{
  let $record := fn:doc($uri)/rec:record
  let $id := fn:string($record/rec:id)
  let $parent-id := $record/rec:parent-id[. ne ""]/fn:string()
  let $_ :=
    if ($uri eq rollup:record-uri($id)) then ()
    else fn:error(xs:QName("ROLLUP-BADRECORD"), "Record id does not match URI " || $uri)
  let $_ := rollup:assert-no-cycle($id, $parent-id, 0)
  let $edge := fn:doc(rollup:edge-uri($uri))/rollup:edge
  let $old-parent-id := $edge/rollup:parent-id/fn:string()
  let $new-rollup := rollup:highest((
    fn:string($record/rec:marking),
    rollup:children($id)/rec:rollup-marking/fn:string()
  ))
  let $pending := map:map()
  return (
    map:put($pending, $id, $new-rollup),
    if (fn:exists($edge) and fn:deep-equal($old-parent-id, $parent-id)) then ()
    else
      xdmp:document-insert(rollup:edge-uri($uri),
        <rollup:edge>
          <rollup:id>{$id}</rollup:id>
          {$parent-id ! <rollup:parent-id>{.}</rollup:parent-id>}
        </rollup:edge>,
        xdmp:default-permissions(), $EDGE-COLLECTION),
    (: re-parented: the previous parent no longer has this record under it :)
    if (fn:exists($old-parent-id) and fn:not($old-parent-id = $parent-id))
    then rollup:recompute-upward($old-parent-id, $pending)
    else (),
    if (fn:exists($parent-id))
    then rollup:recompute-upward($parent-id, $pending)
    else (),
    rollup:write-pending($pending)
  )
};

(:
 : Called by the trigger for a deleted record. The record is already gone, so
 : the edge document is the only way to find the parent it was rolled up into.
 : Children of a deleted record become top-level records.
 :)
declare function rollup:on-delete($uri as xs:string) as empty-sequence()
{
  let $edge := fn:doc(rollup:edge-uri($uri))/rollup:edge
  let $pending := map:map()
  where fn:exists($edge)
  return (
    xdmp:document-delete(rollup:edge-uri($uri)),
    $edge/rollup:parent-id/fn:string() ! rollup:recompute-upward(., $pending),
    rollup:write-pending($pending)
  )
};

(:
 : Recompute one ancestor and keep walking up while the value changes.
 : A statement does not see its own writes, so the values computed so far are
 : kept in $pending (record id -> rollup) and read from there. They are written
 : once at the end: a move walks two chains that can meet at a shared ancestor,
 : and two writes to one node in a statement are a conflict.
 :)
declare function rollup:recompute-upward(
  $id as xs:string,
  $pending as map:map
) as empty-sequence()
{
  let $uri := rollup:record-uri($id)
  let $_ := xdmp:lock-for-update($uri)
  let $record := fn:doc($uri)/rec:record
  where fn:exists($record)
  return
    let $new-rollup := rollup:highest((
      fn:string($record/rec:marking),
      for $child in rollup:children($id)
      return (map:get($pending, fn:string($child/rec:id)), $child/rec:rollup-marking/fn:string())[1]
    ))
    let $current := (map:get($pending, $id), $record/rec:rollup-marking/fn:string())[1]
    return
      if ($current = $new-rollup) then ()
      else (
        map:put($pending, $id, $new-rollup),
        $record/rec:parent-id[. ne ""]/fn:string()
          ! rollup:recompute-upward(., $pending)
      )
};

declare function rollup:write-pending($pending as map:map) as empty-sequence()
{
  for $id in map:keys($pending)
  return rollup:write-rollup(fn:doc(rollup:record-uri($id))/rec:record, map:get($pending, $id))
};

declare function rollup:write-rollup(
  $record as element(rec:record),
  $rollup as xs:string
) as empty-sequence()
{
  let $new := element rec:rollup-marking { $rollup }
  return
    if (fn:empty($record/rec:rollup-marking)) then xdmp:node-insert-child($record, $new)
    else if ($record/rec:rollup-marking eq $rollup) then ()
    else xdmp:node-replace($record/rec:rollup-marking, $new)
};

declare function rollup:assert-no-cycle(
  $id as xs:string,
  $ancestor-id as xs:string?,
  $depth as xs:integer
) as empty-sequence()
{
  if (fn:empty($ancestor-id)) then ()
  else if ($ancestor-id eq $id or $depth gt 10000)
  then fn:error(xs:QName("ROLLUP-CYCLE"), "Record " || $id || " would be its own ancestor")
  else
    rollup:assert-no-cycle($id,
      fn:doc(rollup:record-uri($ancestor-id))/rec:record/rec:parent-id[. ne ""]/fn:string(),
      $depth + 1)
};

(:
 : Independent check used by the tests: recompute every rollup from scratch,
 : top down over the whole subtree, and return the ids whose stored value is wrong.
 :)
declare function rollup:violations() as xs:string*
{
  for $record in fn:collection($COLLECTION)/rec:record
  let $expected := rollup:highest(rollup:subtree-markings($record))
  where fn:not($record/rec:rollup-marking = $expected)
  order by $record/rec:id
  return fn:string($record/rec:id)
};

declare private function rollup:subtree-markings($record as element(rec:record)) as xs:string*
{
  fn:string($record/rec:marking),
  rollup:children(fn:string($record/rec:id)) ! rollup:subtree-markings(.)
};
