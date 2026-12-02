#!/usr/bin/env python3
"""Fills the generated blocks of README.md from the files under out/.

Every number in the README's generated blocks is copied from a run, never typed by hand.
A block looks like:  <!-- BEGIN:name --> ... <!-- END:name -->
Run from migration/schema-discovery after scripts/run-end-to-end.sh and the tests.
"""
import json
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "out"


def read(rel):
    return (OUT / rel).read_text(encoding="utf-8").rstrip() + "\n"


def demote(md, levels=2):
    """Pushes headings down so an embedded report nests under the README's own headings."""
    return re.sub(r"^(#+) ", lambda m: "#" * (len(m.group(1)) + levels) + " ", md, flags=re.M)


def corpus_summary():
    rows = ["| Corpus | Collection | Documents read | Profiled as records | Not profiled | Leaf fields: structured / semi-structured / unstructured | Fields with a WARN ambiguity |",
            "|---|---|---:|---:|---:|---|---:|"]
    for corpus in ("repo", "synthetic"):
        p = json.loads(read(f"{corpus}/profile.json"))
        for c in p["collections"]:
            k = c["fieldsByClassification"]
            warned = sum(1 for f in c["fields"] if not f["container"] and any(a["severity"] == "WARN" for a in f["ambiguities"]))
            label = corpus + (" (SYNTHETIC)" if p["synthetic"] else "")
            rows.append(f"| {label} | `{c['name']}` | {c['documents']} | {c['recordsProfiled']} | {len(c['notProfiled'])} | "
                        f"{k['structured']} / {k['semi-structured']} / {k['unstructured']} | {warned} |")
    return "\n".join(rows) + "\n"


def load_summary():
    rows = ["| Corpus | Entity | Documents read | Loaded (typed row + JSONB) | Rejected documents | Reject rows by reason | Indexed in OpenSearch |",
            "|---|---|---:|---:|---:|---|---:|"]
    for corpus in ("repo", "synthetic"):
        s = json.loads(read(f"{corpus}/load-summary.json"))
        for e in s["entities"]:
            reasons = ", ".join(f"{k} {v}" for k, v in e["rejectsByReason"].items()) or "none"
            label = corpus + (" (SYNTHETIC)" if corpus == "synthetic" else "")
            rows.append(f"| {label} | `{e['entity']}` | {e['documents']} | {e['loaded']} | {e['rejectedDocuments']} | {reasons} | {e['indexed']} |")
    return "\n".join(rows) + "\n"


def decisions(corpus):
    d = json.loads((ROOT / "corpora" / corpus / "decisions.json").read_text(encoding="utf-8"))
    rows = ["| Entity | Field | Source path(s) | Decision | Why |", "|---|---|---|---|---|"]
    for e in d["entities"]:
        for f in e["fields"]:
            what = f["role"] + (" " + f["type"] if f.get("type") else "") + (", required" if f.get("required") else "")
            if f.get("dateFormats"):
                what += "<br>accepts " + ", ".join(f"`{x}`" for x in f["dateFormats"])
            paths = ", ".join(f"`{p}`" for p in f["paths"])
            rows.append(f"| `{e['entity']}` | `{f['name']}` | {paths} | {what} | {f.get('rationale', '')} |")
    return "\n".join(rows) + "\n"


def test_cases():
    lines = []
    total = failed = skipped = 0
    for report in sorted((ROOT / "target" / "surefire-reports").glob("TEST-*.xml")):
        suite = ET.parse(report).getroot()
        lines.append(f"{suite.get('name')}: tests={suite.get('tests')} failures={suite.get('failures')} "
                     f"errors={suite.get('errors')} skipped={suite.get('skipped')} time={suite.get('time')}s")
        for case in suite.findall("testcase"):
            bad = case.find("failure") is not None or case.find("error") is not None
            skip = case.find("skipped") is not None
            total += 1
            failed += bad
            skipped += skip
            lines.append(f"  {'FAIL' if bad else 'SKIP' if skip else 'PASS'}  {case.get('name')}  ({case.get('time')}s)")
    lines.append(f"TOTAL tests={total} failed={failed} skipped={skipped}")
    text = "\n".join(lines) + "\n"
    (OUT / "test-cases.txt").write_text(text, encoding="utf-8")
    return "```text\n" + text + "```\n"


def maven_summary():
    keep = [l for l in read("test-output.txt").splitlines()
            if re.search(r"Tests run:|BUILD|Running schemadiscovery|Total time", l)]
    return "```text\n" + "\n".join(keep) + "\n```\n"


def api_example(prefix):
    text = read("api-requests.txt")
    start = text.index("### GET " + prefix)
    end = text.find("\n### GET ", start + 1)
    return "```text\n" + text[start:end if end > 0 else len(text)].rstrip() + "\n```\n"


BLOCKS = {
    "corpus-summary": corpus_summary,
    "profile-repo": lambda: demote(read("repo/profile.md")),
    "profile-synthetic": lambda: demote(read("synthetic/profile.md")),
    "decisions-repo": lambda: decisions("repo"),
    "decisions-synthetic": lambda: decisions("synthetic"),
    "ddl-synthetic": lambda: "```sql\n" + read("synthetic/schema.sql") + "```\n",
    "load-summary": load_summary,
    "dictionary-incident": lambda: demote(read("synthetic/contract/incident.dictionary.md")),
    "api-combined": lambda: api_example("/api/entities/incident/records?q=overheating"),
    "api-rejects-person": lambda: api_example("/api/rejects?entity=person"),
    "api-load-status": lambda: api_example("/api/entities/incident/dictionary"),
    "test-cases": test_cases,
    "maven-summary": maven_summary,
}

readme = (ROOT / "README.md").read_text(encoding="utf-8")
for name, build in BLOCKS.items():
    pattern = re.compile(rf"(<!-- BEGIN:{name} -->\n).*?(<!-- END:{name} -->)", re.S)
    if not pattern.search(readme):
        raise SystemExit(f"README.md has no block named {name}")
    content = build()
    readme = pattern.sub(lambda m: m.group(1) + content + m.group(2), readme)
(ROOT / "README.md").write_text(readme, encoding="utf-8")
print("README.md blocks refreshed:", ", ".join(BLOCKS))
