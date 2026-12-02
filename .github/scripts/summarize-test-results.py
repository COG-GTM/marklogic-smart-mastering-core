#!/usr/bin/env python3
"""Print a Markdown table of per-suite counts from marklogic-unit-test JUnit XML files."""
import glob
import sys
import xml.etree.ElementTree as ET

results_dir = sys.argv[1] if len(sys.argv) > 1 else "build/test-results/marklogic-unit-test"
files = sorted(glob.glob(results_dir + "/TEST-*.xml"))
if not files:
    sys.exit("No TEST-*.xml files found in " + results_dir)

rows = []
failed = []
for path in files:
    suite = ET.parse(path).getroot()
    cases = suite.findall("testcase")
    bad = [c for c in cases if c.find("failure") is not None or c.find("error") is not None]
    rows.append((suite.get("name"), len(cases), len(cases) - len(bad), len(bad)))
    failed += [(suite.get("name"), c.get("name")) for c in bad]

print("| Suite | Tests | Passed | Failed |")
print("| --- | ---: | ---: | ---: |")
for name, total, ok, bad in rows:
    print(f"| {name} | {total} | {ok} | {bad} |")
print(f"| **Total ({len(rows)} suites)** | **{sum(r[1] for r in rows)}** | **{sum(r[2] for r in rows)}** | **{sum(r[3] for r in rows)}** |")
if failed:
    print("\nFailed tests:\n")
    for suite, case in failed:
        print(f"- {suite} / {case}")
