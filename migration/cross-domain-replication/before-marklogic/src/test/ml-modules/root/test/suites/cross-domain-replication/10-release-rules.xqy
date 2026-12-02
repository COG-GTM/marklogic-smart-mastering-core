xquery version "1.0-ml";

(: SYNTHETIC EXAMPLE. The release rules and the redaction on their own, for inputs the shared scenarios do not write. :)
import module namespace test = "http://marklogic.com/test" at "/test/test-helper.xqy";
import module namespace xdr = "http://example.org/synthetic/xdr" at "/xdr/xdr-lib.xqy";

declare namespace rec = "http://example.org/synthetic/record";

declare variable $policy :=
  <xdr:policy>
    <xdr:target>domain-b</xdr:target>
    <xdr:ceiling>LEVEL-2</xdr:ceiling>
    <xdr:redact>internal-notes</xdr:redact>
  </xdr:policy>;

declare function local:rule($hold as xs:string?) as xs:string
{
  let $record :=
    <rec:record>
      <rec:id>RULE-1</rec:id>
      <rec:marking>LEVEL-1</rec:marking>
      {$hold ! <rec:release-hold>{.}</rec:release-hold>}
    </rec:record>
  let $decision := xdr:decide($record, $policy)
  return $decision/xdr:outcome || "/" || $decision/xdr:rule
};

(: only an absent or explicitly false hold lets a record cross :)
test:assert-equal("RELEASED/at-or-below-ceiling", local:rule(())),
test:assert-equal("RELEASED/at-or-below-ceiling", local:rule("false")),
for $hold in ("true", "1", "TRUE", "yes", "")
return test:assert-equal("WITHHELD/release-hold", local:rule($hold), "hold value '" || $hold || "'"),

(: internal notes are removed wherever they are :)
let $copy := xdr:redact(
  document {
    <rec:record internal-notes="Synthetic note in an attribute">
      <rec:id>RULE-2</rec:id>
      <rec:marking>LEVEL-1</rec:marking>
      <rec:internal-notes>Synthetic note</rec:internal-notes>
      <rec:details kept="yes">
        <rec:summary>Synthetic summary</rec:summary>
        <rec:internal-notes>Synthetic nested note</rec:internal-notes>
      </rec:details>
    </rec:record>
  }, $policy)
return (
  test:assert-not-exists($copy//*[fn:local-name(.) = "internal-notes"]),
  test:assert-not-exists($copy//@internal-notes),
  test:assert-false(fn:contains(xdmp:quote($copy), "note")),
  test:assert-equal("RULE-2", fn:string($copy/rec:record/rec:id)),
  test:assert-equal("Synthetic summary", fn:string($copy/rec:record/rec:details/rec:summary)),
  test:assert-equal("yes", fn:string($copy/rec:record/rec:details/@kept))
)
