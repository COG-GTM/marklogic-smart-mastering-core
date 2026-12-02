#!/usr/bin/env python3
"""Check the hand-written as-is -> to-be field mapping against the real DDL, index mappings and
as-is model, then render to-be/MAPPING.md.  Fails on any inconsistency:

  * a PostgreSQL target that is not a column (or view) in to-be/postgres/001_schema.sql
  * an OpenSearch target that is not a field in to-be/opensearch/*.json
  * a DDL column or mapped index field that no mapping row uses
  * a code-derived as-is field (scripts/model_claims.json) with no mapping row
  * a decision id that is not a heading in to-be/OPEN-DECISIONS.md
"""
import json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = os.path.join(HERE, "..")
rd = lambda p: open(os.path.join(BASE, p), encoding="utf-8").read()


def ddl_columns(sql):
    cols, views = set(), set()
    sql = re.sub(r"--[^\n]*", "", sql)
    for m in re.finditer(r"CREATE TABLE (\w+) \((.*?)\n\);", sql, flags=re.S):
        for line in m.group(2).split("\n"):
            w = line.strip().split(" ")[0]
            if w and w not in ("CONSTRAINT", "PRIMARY", "FOREIGN", "UNIQUE", "CHECK") and re.fullmatch(r"\w+", w):
                cols.add("%s.%s" % (m.group(1), w))
    for m in re.finditer(r"CREATE VIEW (\w+)", sql):
        views.add(m.group(1))
    return cols, views


def os_fields(index, props, prefix=""):
    out = set()
    for k, v in props.items():
        if "properties" in v:
            out |= os_fields(index, v["properties"], prefix + k + ".")
        elif v.get("type") == "object" and v.get("dynamic"):
            out.add("%s.%s%s.*" % (index, prefix, k))
        else:
            out.add("%s.%s%s" % (index, prefix, k))
    return out


def main():
    rows = [dict(zip(rd("to-be/field-mapping.psv").split("\n")[0].split("|"), l.split("|"))) for l in rd("to-be/field-mapping.psv").strip().split("\n")[1:]]
    cols, views = ddl_columns(rd("to-be/postgres/001_schema.sql"))
    fields = set()
    for f in sorted(os.listdir(os.path.join(BASE, "to-be/opensearch"))):
        ix = f[:-5]
        fields |= os_fields(ix, json.loads(rd("to-be/opensearch/" + f))["mappings"]["properties"]) | {ix + "._id"}
    decisions = set(re.findall(r"^## (OD-\d+)", rd("to-be/OPEN-DECISIONS.md"), flags=re.M))
    errors, used_cols, used_fields = [], set(), set()
    for r in rows:
        if len(r) != 7:
            errors.append("row does not have 7 columns: %s" % r)
            continue
        for t in [x.strip() for x in r["postgres"].split(";") if x.strip() not in ("", "-")]:
            if t.endswith("(view)"):
                if t.split(" ")[0] not in views:
                    errors.append("view not in DDL: " + t)
            elif t not in cols:
                errors.append("column not in DDL: %s (row %s / %s)" % (t, r["doc_type"], r["as_is_field"]))
            else:
                used_cols.add(t)
        for t in [x.strip() for x in r["opensearch"].split(";") if x.strip() not in ("", "-")]:
            if t not in fields:
                errors.append("field not in an index mapping: %s (row %s / %s)" % (t, r["doc_type"], r["as_is_field"]))
            else:
                used_fields.add(t)
        for d in [x.strip() for x in r["decision"].split(",") if x.strip()]:
            if d not in decisions:
                errors.append("decision not in OPEN-DECISIONS.md: %s" % d)
    errors += ["DDL column with no mapping row: " + c for c in sorted(cols - used_cols)]
    errors += ["index field with no mapping row: " + f for f in sorted(fields - used_fields - {"mdm-content._id"}) if not f.endswith("._id")]
    claims = json.loads(rd("scripts/model_claims.json"))
    mapped = {(r["doc_type"], r["as_is_field"]) for r in rows}
    for t in claims["doc_types"]:
        for f in t.get("fields", []):
            if (t["id"], f["path"]) not in mapped:
                errors.append("code-derived as-is field with no mapping row: %s %s" % (t["id"], f["path"]))
    used_dec = {d.strip() for r in rows for d in r["decision"].split(",") if d.strip()}
    summary = {"mapping_rows": len(rows), "ddl_columns": len(cols), "ddl_columns_mapped": len(used_cols), "ddl_views": len(views),
               "opensearch_fields": len([f for f in fields if not f.endswith("._id")]), "opensearch_fields_mapped": len([f for f in used_fields if not f.endswith("._id")]),
               "rows_with_open_decision": sum(1 for r in rows if r["decision"].strip()), "open_decisions": len(decisions),
               "open_decisions_referenced_by_mapping": len(used_dec), "errors": len(errors)}
    if errors:
        print("\n".join(errors)); print(json.dumps(summary)); sys.exit(1)
    esc = lambda s: s.replace("|", "\\|").replace("*", "\\*")
    L = ["# Field-by-field mapping: as-is to to-be (generated)\n",
         "Rendered from [`field-mapping.psv`](field-mapping.psv) by `docs/schema/scripts/check_mapping.py`, which also checks every target against the DDL and the index mappings. Edit the `.psv`, not this file.\n",
         "%d rows. %d of %d DDL columns and %d of %d index fields are the target of at least one row. %d rows depend on an open decision.\n" % (summary["mapping_rows"], summary["ddl_columns_mapped"], summary["ddl_columns"], summary["opensearch_fields_mapped"], summary["opensearch_fields"], summary["rows_with_open_decision"])]
    cur = None
    for r in rows:
        if r["doc_type"] != cur:
            cur = r["doc_type"]
            L += ["\n## %s\n" % cur, "| as-is field | as-is type, cardinality | PostgreSQL | OpenSearch | transform | decision |", "|---|---|---|---|---|---|"]
        tick = lambda s: "<br>".join("`%s`" % x.strip() for x in s.split(";")) if s.strip() not in ("", "-") else "-"
        L.append("| %s | %s | %s | %s | %s | %s |" % (esc(r["as_is_field"]), esc(r["as_is_type"]), tick(r["postgres"]), tick(r["opensearch"]), esc(r["transform"]),
                                                    ", ".join("[%s](OPEN-DECISIONS.md#%s)" % (d.strip(), d.strip().lower()) for d in r["decision"].split(",") if d.strip())))
    open(os.path.join(BASE, "to-be/MAPPING.md"), "w", encoding="utf-8").write("\n".join(L) + "\n")
    json.dump(summary, open(os.path.join(BASE, "to-be/mapping-check.json"), "w"), indent=1)
    print(json.dumps(summary))


if __name__ == "__main__":
    main()
