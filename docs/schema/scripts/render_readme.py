#!/usr/bin/env python3
"""Render docs/schema/README.md from scripts/README.tmpl.md.  Every {{...}} placeholder is
resolved from a generated output file; a missing key is an error, so no number in the README
can be typed by hand."""
import json, os, re, sys

BASE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
rd = lambda p: open(os.path.join(BASE, p), encoding="utf-8").read()
SRC = {"a": json.loads(rd("as-is/as-is-model.json")), "amb": json.loads(rd("ambiguity/ambiguity.json")),
       "v": json.loads(rd("validation/output/load-report.json")), "m": json.loads(rd("to-be/mapping-check.json"))}
v = SRC["v"]
v["failed_count"], v["opensearch_failed_count"] = len(v["failed"]), len(v["opensearch_failed"])
v["empty_table_count"] = len(v["postgres_tables_without_sample_data"])


def table(headers, rows):
    c = lambda x: str(x).replace("|", "\\|")
    return "\n".join(["| " + " | ".join(headers) + " |", "|" + "|".join("---" for _ in headers) + "|"] + ["| " + " | ".join(c(x) for x in r) + " |" for r in rows])


def tables(name):
    a, amb = SRC["a"], SRC["amb"]
    if name == "doc_types":
        acc = a["access"]
        def mods(t, k):
            return len({x["module"] for x in acc if x["type"] == t and x["kind"] == k})
        return table(["document type", "format", "sample files", "modules writing", "modules reading"],
                     [(t["name"], t["format"], sum(a["sample_counts"].get(t["id"], {}).values()), mods(t["id"], "W"), mods(t["id"], "R")) for t in a["doc_types"]])
    if name == "scan_summary":
        return table(["measure", "value"], a["summary"].items())
    if name == "ambiguity":
        return table(["kind", "findings", "need a human decision"], [(k, x["findings"], x["human"]) for k, x in amb["summary"]["by_kind"].items()])
    if name == "structure":
        return table(["document type", "structured", "unstructured", "container", "no value in samples"],
                     [(k, x.get("structured", 0), x.get("unstructured", 0), x.get("container", 0), x.get("no value in samples", 0)) for k, x in sorted(amb["summary"]["class_by_doc_type"].items())])
    if name == "pg_counts":
        return table(["table", "rows"], v["postgres_row_counts"].items())
    if name == "os_counts":
        return table(["index", "documents"], v["opensearch_doc_counts"].items())
    if name == "checks":
        return table(["check", "expected", "actual", "result"], [(c["check"], c["expected"], c["actual"], "pass" if c["pass"] else "FAIL") for c in v["checks"]])
    if name == "decisions":
        rows = re.findall(r"^\| (OD-\d+) \| (.*?) \| (.*?) \|$", rd("to-be/OPEN-DECISIONS.md"), flags=re.M)
        return table(["id", "decision", "built here as a working default"], [("[%s](to-be/OPEN-DECISIONS.md#%s)" % (i, i.lower()), d, b) for i, d, b in rows])
    sys.exit("unknown table " + name)


def resolve(m):
    key = m.group(1).strip()
    if key.startswith("include:"):
        return rd(key[8:]).rstrip("\n")
    if key.startswith("table:"):
        return tables(key[6:])
    cur = SRC
    for part in key.split("."):
        if not isinstance(cur, dict) or part not in cur:
            sys.exit("README placeholder not found in generated outputs: " + key)
        cur = cur[part]
    return str(cur)


def main():
    out = re.sub(r"\{\{([^{}]+)\}\}", resolve, rd("scripts/README.tmpl.md"))
    # every table in the DDL must appear in the to-be diagram
    ddl_tables = set(re.findall(r"CREATE TABLE (\w+)", rd("to-be/postgres/001_schema.sql")))
    missing = [t for t in sorted(ddl_tables) if not re.search(r"\b%s\b" % t.upper(), out)]
    if missing:
        sys.exit("tables missing from the to-be diagram in the README: %s" % missing)
    open(os.path.join(BASE, "README.md"), "w", encoding="utf-8").write(out)
    print("README.md rendered, %d placeholders" % len(re.findall(r"\{\{([^{}]+)\}\}", rd("scripts/README.tmpl.md"))))


if __name__ == "__main__":
    main()
