#!/usr/bin/env python3
"""Generate the migration inventory under docs/migration from the source tree.

Usage (from the repository root, Python 3.8+, standard library only):

    python3 docs/migration/tools/inventory.py          # rewrite the generated files
    python3 docs/migration/tools/inventory.py --check  # exit 1 if they are out of date

Inputs:  src/main, src/test/ml-modules/root/test/suites, examples (trigger definitions only),
         and the hand-written purposes.json, feature_map.json, waves.json, README.template.md.
Outputs: README.md, INVENTORY.md, FEATURE-MAPPING.md, DEPENDENCIES.md, WAVE-PLAN.md, inventory.json.
"""
import json
import os
import re
import sys
from collections import Counter, defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
OUT = os.path.join(REPO, "docs", "migration")
sys.dont_write_bytecode = True
sys.path.insert(0, HERE)
os.chdir(REPO)
import analyze  # noqa: E402

PREFIX = "src/main/ml-modules/"
VERDICTS = ("risk", "rework", "clean")
VERDICT_LABEL = {"risk": "RISK: no clean equivalent", "rework": "Rework", "clean": "Direct"}
AREAS = [
    ("rest", "REST resources and transforms", lambda p: p.startswith((analyze.SERVICES, analyze.TRANSFORMS))),
    ("orchestration", "Match-and-merge orchestration", lambda p: p.endswith(("/impl/process.xqy", "/process-records.xqy", "/match-and-merge-trigger.xqy", "/collector.xqy"))),
    ("matching", "Matching", lambda p: "/matcher-impl/" in p or p.endswith("/matcher.xqy")),
    ("algorithms", "Match algorithms", lambda p: "/algorithms/" in p),
    ("merging", "Merging and survivorship", lambda p: "/survivorship/" in p or p.endswith("/merging.xqy")),
    ("auditing", "Auditing and history", lambda p: "/auditing/" in p),
    ("loading", "Run-time function loading", lambda p: "/function-extension/" in p),
    ("vendored", "Vendored XML update library", lambda p: "/mlpm_modules/" in p),
    ("shared", "Shared (constants, collections, entity model, telemetry)", lambda p: True),
]


def fail(msg):
    sys.exit("inventory.py: " + msg)


def short(path):
    return path[len(PREFIX):] if path.startswith(PREFIX) else path


def code(path):
    return "`%s`" % short(path)


def area_of(path):
    return next(a for a, _, test in AREAS if test(path))


def node_id(path):
    return re.sub(r"\W+", "_", os.path.splitext(short(path))[0])


def table(headers, rows):
    out = ["| " + " | ".join(headers) + " |", "|" + "|".join(["---"] * len(headers)) + "|"]
    for row in rows:
        out.append("| " + " | ".join(str(c).replace("|", "\\|").replace("\n", " ") for c in row) + " |")
    return "\n".join(out)


def plural(n, word):
    return "%d %s%s" % (n, word, "" if n == 1 else "s")


# ---------------------------------------------------------------- model

def build():
    data = analyze.analyze()
    modules = data["modules"]
    by_path = {m["path"]: m for m in modules}

    purposes = json.load(open(os.path.join(HERE, "purposes.json")))["purposes"]
    missing = sorted(set(by_path) - set(purposes))
    stale = sorted(set(purposes) - set(by_path))
    if missing or stale:
        fail("purposes.json out of step with src/main. Missing: %s. Stale: %s." % (missing, stale))
    for m in modules:
        m["purpose"] = purposes[m["path"]]
        m["area"] = area_of(m["path"])

    # --- MarkLogic-only tokens per module
    for m in modules:
        tokens = Counter()
        for k, lines in m["builtins"].items():
            tokens[k] += len(lines)
        named = Counter({k: len(v) for k, v in m["builtin_name_refs"].items()})
        for k, lines in m["markers"].items():
            tokens[k] += len(lines)
        for lib in sorted({i["marklogic_library"] for i in m["imports"] if i["marklogic_library"]}):
            tokens["lib:" + lib] += 1
        m["tokens"] = dict(sorted(tokens.items()))
        m["named_tokens"] = dict(sorted(named.items()))
        m["marklogic_libraries"] = sorted({i["marklogic_library"] for i in m["imports"] if i["marklogic_library"]})
        m["builtin_call_count"] = sum(len(v) for v in m["builtins"].values())
        m["builtin_distinct"] = len(m["builtins"])

    cfg = data["config"]
    config_tokens = Counter()
    config_tokens["config:range-element-index"] = len(cfg["range_element_indexes"])
    for s in cfg["database_settings"]:
        config_tokens["config:database-setting:" + s["setting"]] += 1
    config_tokens["config:rest-api"] = len(cfg["rest_api"])
    config_tokens["config:rest-properties"] = len(cfg["rest_properties"])
    config_tokens["config:search-options"] = len(cfg["search_options"])
    config_tokens["config:rest-metadata"] = len(cfg["rest_metadata"])
    config_tokens["config:trigger-definition"] = len(cfg["trigger_definitions_in_src_main"])
    config_tokens = {k: v for k, v in config_tokens.items() if v or k == "config:trigger-definition"}

    # --- feature mapping
    rules = json.load(open(os.path.join(HERE, "feature_map.json")))["rules"]
    def no_digits(text, where):
        # Hand-written text that reaches README.md may not carry numbers of its own.
        if re.search(r"\d", re.sub(r"`[^`]*`", "", text)):
            fail("hand-typed digit outside a code span in %s: %r" % (where, text[:80]))
    for r in rules:
        if r["verdict"] == "risk":   # feature and note of risk rows are printed in README.md
            no_digits(r["feature"] + r["note"], "feature_map.json rule " + r["id"])
        r["_rx"] = [re.compile(x) for x in r["match"]]
        if r["verdict"] not in VERDICTS:
            fail("feature_map.json: bad verdict in rule %s" % r["id"])

    def rule_for(token):
        for r in rules:
            if any(rx.fullmatch(token) for rx in r["_rx"]):
                return r["id"]
        return None

    all_tokens = set(config_tokens)
    for m in modules:
        all_tokens |= set(m["tokens"]) | set(m["named_tokens"])
    token_rule = {t: rule_for(t) for t in sorted(all_tokens)}
    unmapped = sorted(t for t, r in token_rule.items() if r is None)
    if unmapped:
        fail("feature_map.json has no rule for: " + ", ".join(unmapped))
    usage = {r["id"]: {"uses": 0, "named_only": 0, "tokens": Counter(), "named": Counter(),
                       "modules": Counter(), "config": Counter()} for r in rules}
    for m in modules:
        m["rules"] = Counter()
        for t, n in m["tokens"].items():
            u = usage[token_rule[t]]
            u["uses"] += n
            u["tokens"][t] += n
            u["modules"][m["path"]] += n
            m["rules"][token_rule[t]] += n
        for t, n in m["named_tokens"].items():
            u = usage[token_rule[t]]
            u["named"][t] += n
            u["modules"][m["path"]] += 0
            m["rules"][token_rule[t]] += 0
        m["rules"] = dict(sorted(m["rules"].items()))
    for t, n in config_tokens.items():
        usage[token_rule[t]]["config"][t] += n
    unused = [r["id"] for r in rules if not (usage[r["id"]]["tokens"] or usage[r["id"]]["named"] or usage[r["id"]]["config"])]
    if unused:
        fail("feature_map.json rules that match nothing in the code: " + ", ".join(unused))
    for r in rules:
        u = usage[r["id"]]
        u["named_only"] = sum(n for t, n in u["named"].items() if t not in u["tokens"])

    # --- function-level reach from each entry point
    def expand_whole(m):
        return sorted(set(m["lookup_by_name_imports"]) | set(m["path_string_refs"]))

    def reach(entry):
        touched = defaultdict(set)
        stack = [(entry, f["name"].split(":")[-1]) for f in by_path[entry]["functions"]] + [(entry, None)]
        seen = set()
        while stack:
            path, fn = stack.pop()
            if (path, fn) in seen:
                continue
            seen.add((path, fn))
            m = by_path[path]
            first_touch = path not in touched
            touched[path]
            if fn is not None:
                touched[path].add(fn)
                stack.extend(m["_func_edges"].get(fn, ()))
            if first_touch:
                stack.extend(m["_func_edges"].get("(module body)", ()))
                for t in expand_whole(m):
                    stack.extend((t, f["name"].split(":")[-1]) for f in by_path[t]["functions"])
                    stack.append((t, None))
        return {p: sorted(touched[p]) for p in sorted(touched)}

    entries = {}
    for m in modules:
        if m["kind"] in ("rest-resource", "rest-transform", "main-module"):
            name = os.path.splitext(os.path.basename(m["path"]))[0]
            if name in entries:
                fail("two entry points share the name " + name)
            entries[name] = m["path"]
            m["entry_name"] = name
    reach_by_entry = {name: reach(path) for name, path in entries.items()}

    waves = json.load(open(os.path.join(HERE, "waves.json")))["waves"]
    assigned = [e for w in waves for e in w["entry_points"]]
    if sorted(assigned) != sorted(entries):
        fail("waves.json entry points differ from the code. Missing: %s. Unknown: %s."
             % (sorted(set(entries) - set(assigned)), sorted(set(assigned) - set(entries))))
    for w in waves:
        no_digits(w["title"] + w["why"], "waves.json wave " + w["id"])
    order = {w["id"]: i for i, w in enumerate(waves)}
    module_wave, function_wave = {}, {}
    for w in waves:
        for e in w["entry_points"]:
            for path, fns in reach_by_entry[e].items():
                if path not in module_wave or order[w["id"]] < order[module_wave[path]]:
                    module_wave[path] = w["id"]
                for fn in fns:
                    key = (path, fn)
                    if key not in function_wave or order[w["id"]] < order[function_wave[key]]:
                        function_wave[key] = w["id"]
    for m in modules:
        m["wave"] = module_wave.get(m["path"])
        names = sorted({f["name"].split(":")[-1] for f in m["functions"]})
        m["function_waves"] = {n: function_wave.get((m["path"], n)) for n in names}
        m["needed_by_entry_points"] = sorted(e for e, r in reach_by_entry.items() if m["path"] in r)
    for w in waves:
        w["modules_first_needed"] = sorted(p for p, wid in module_wave.items() if wid == w["id"])
        w["functions_first_needed"] = sorted("%s :: %s" % (p, f) for (p, f), wid in function_wave.items() if wid == w["id"])
    return {"modules": modules, "by_path": by_path, "config": cfg, "config_tokens": config_tokens,
            "suites": data["suites"], "cycles": data["cycles"], "rules": rules, "usage": usage,
            "token_rule": token_rule, "waves": waves, "entries": entries, "reach": reach_by_entry}


# ---------------------------------------------------------------- numbers

def facts(model):
    ms = model["modules"]
    f = {}
    f["n_modules"] = len(ms)
    f["n_xquery"] = sum(m["language"] == "xquery" for m in ms)
    f["n_sjs"] = sum(m["language"] == "javascript" for m in ms)
    f["n_lines"] = sum(m["lines"]["total"] for m in ms)
    f["n_code_lines"] = sum(m["lines"]["code"] for m in ms)
    for kind in ("rest-resource", "rest-transform", "main-module", "library", "vendored-library"):
        f["n_" + kind.replace("-", "_")] = sum(m["kind"] == kind for m in ms)
    f["n_vendored_lines"] = sum(m["lines"]["total"] for m in ms if m["kind"] == "vendored-library")
    f["n_functions"] = sum(len(m["functions"]) for m in ms)
    f["n_public_functions"] = sum(not fn["private"] for m in ms for fn in m["functions"])
    f["n_private_functions"] = f["n_functions"] - f["n_public_functions"]
    f["n_builtin_calls"] = sum(m["builtin_call_count"] for m in ms)
    distinct = set()
    named = set()
    for m in ms:
        distinct |= set(m["builtins"])
        named |= set(m["builtin_name_refs"])
    f["n_builtin_distinct"] = len(distinct)
    f["n_builtin_named_only"] = len(named - distinct)
    by_prefix = Counter()
    for m in ms:
        for k, v in m["builtins"].items():
            by_prefix[k.split(":")[0]] += len(v)
    f["_by_prefix"] = by_prefix
    f["_distinct_by_prefix"] = Counter(k.split(":")[0] for k in distinct)
    f["n_edges"] = sum(len(m["depends_on"]) for m in ms)
    f["n_cycles"] = len(model["cycles"])
    f["n_cycle_modules"] = sum(len(c) for c in model["cycles"])
    f["n_dynamic_sites"] = sum(len(m["dynamic_dispatch"]) for m in ms)
    f["n_dynamic_modules"] = sum(bool(m["dynamic_dispatch"]) for m in ms)
    f["n_module_level_maps"] = sum(len(m["markers"].get("state:module-level-map", [])) for m in ms)
    f["n_sparql_calls"] = sum(len(m["builtins"].get("sem:sparql", [])) for m in ms)
    f["n_lock_calls"] = sum(len(m["builtins"].get("xdmp:lock-for-update", [])) + len(m["builtin_name_refs"].get("xdmp:lock-for-update", [])) for m in ms)
    f["n_marklogic_libraries"] = len({l for m in ms for l in m["marklogic_libraries"]})
    f["n_unresolved_calls"] = sum(len(m["unresolved_calls"]) for m in ms)
    f["n_unresolved_imports"] = sum(i["unresolved"] for m in ms for i in m["imports"])
    for level in ("direct", "path-reference", "transitive-only", "none"):
        f["n_cov_" + level.replace("-", "_")] = sum(m["test_coverage"]["level"] == level for m in ms)
    entry = [m for m in ms if m.get("entry_name")]
    f["n_entry_points"] = len(entry)
    f["n_entry_direct"] = sum(m["test_coverage"]["level"] == "direct" for m in entry)
    f["n_entry_untested"] = f["n_entry_points"] - f["n_entry_direct"]
    f["n_suites"] = len(model["suites"])
    f["n_test_files"] = sum(len(s["test_files"]) for s in model["suites"].values())
    f["n_suite_files"] = sum(s["files"] for s in model["suites"].values())
    pub = sum(len(m["public_function_names"]) for m in ms if not m.get("entry_name"))
    called = sum(len(m["public_functions_called_by_tests"]) for m in ms if not m.get("entry_name"))
    f["n_library_public_names"] = pub
    f["n_library_public_called"] = called
    f["n_library_public_uncalled"] = pub - called
    f["n_rules"] = len(model["rules"])
    for v in VERDICTS:
        f["n_rules_" + v] = sum(r["verdict"] == v for r in model["rules"])
        f["n_uses_" + v] = sum(model["usage"][r["id"]]["uses"] for r in model["rules"] if r["verdict"] == v)
    f["n_waves"] = len(model["waves"])
    f["n_unassigned_modules"] = sum(m["wave"] is None for m in ms)
    cfg = model["config"]
    f["n_range_indexes"] = len(cfg["range_element_indexes"])
    f["n_rest_metadata"] = len(cfg["rest_metadata"])
    f["n_search_options"] = len(cfg["search_options"])
    f["n_triggers_src_main"] = len(cfg["trigger_definitions_in_src_main"])
    f["n_triggers_examples"] = len(cfg["trigger_definitions_elsewhere"])
    f["n_config_files"] = len(cfg["files"])
    biggest = max(ms, key=lambda m: m["lines"]["total"])
    f["biggest_module"] = code(biggest["path"])
    f["biggest_module_lines"] = biggest["lines"]["total"]
    hub = max(ms, key=lambda m: len(m["callers"]))
    f["most_called_module"] = code(hub["path"])
    f["most_called_module_callers"] = len(hub["callers"])
    return f


# ---------------------------------------------------------------- renderers

GENERATED = "<!-- Generated by docs/migration/tools/inventory.py. Do not edit by hand; edit the tool or its input files and re-run. -->\n"


def cov_label(m):
    return {"direct": "direct", "path-reference": "named in test data", "transitive-only": "indirect only", "none": "none"}[m["test_coverage"]["level"]]


def render_inventory(model, f):
    ms = model["modules"]
    o = [GENERATED, "# Module inventory\n"]
    o.append("Every XQuery and Server-Side JavaScript module under `src/main` (%d files, %d lines), "
             "followed by the non-code configuration under `src/main`. Paths are relative to `%s`.\n"
             % (f["n_modules"], f["n_lines"], PREFIX))
    o.append("How to read it: *callers* and *callees* are modules of this repo linked by a resolved function call, "
             "a variable reference, an import or a module path string. *MarkLogic-only calls* counts calls to functions in "
             "MarkLogic namespaces (`xdmp:`, `cts:`, `sem:`, `map:`, `json:`, `spell:`, `thsr:`, `es:`) plus the standard `fn:` "
             "functions that read the database (`fn:doc`, `fn:collection`, `fn:doc-available`, `fn:base-uri`). "
             "*Tests* says how the suites under `src/test` reach the module; see [WAVE-PLAN.md](WAVE-PLAN.md#test-coverage).\n")
    o.append("## Summary\n")
    rows = []
    for m in ms:
        pub = sum(not x["private"] for x in m["functions"])
        rows.append([code(m["path"]), m["kind"], m["lines"]["total"], m["lines"]["code"], pub,
                     len(m["functions"]) - pub, len(m["callers"]), len(m["depends_on"]),
                     m["builtin_call_count"], m["builtin_distinct"], cov_label(m), m["wave"] or "-"])
    o.append(table(["Module", "Kind", "Lines", "Code lines", "Public fns", "Private fns", "Callers", "Callees",
                    "MarkLogic-only calls", "Distinct", "Tests", "Wave"], rows))
    o.append("\n**Totals:** %d modules, %d lines (%d code lines), %d functions (%d public, %d private), "
             "%d calls to %d distinct MarkLogic-only functions.\n"
             % (f["n_modules"], f["n_lines"], f["n_code_lines"], f["n_functions"], f["n_public_functions"],
                f["n_private_functions"], f["n_builtin_calls"], f["n_builtin_distinct"]))
    o.append("## MarkLogic-only calls by prefix\n")
    o.append(table(["Prefix", "Calls", "Distinct functions"],
                   [["`%s:`" % p, n, f["_distinct_by_prefix"][p]] for p, n in sorted(f["_by_prefix"].items(), key=lambda x: (-x[1], x[0]))]))
    o.append("\n## Modules\n")
    for m in ms:
        o.append("### %s\n" % code(m["path"]))
        o.append("- **Purpose:** %s" % m["purpose"])
        if m["source_comment"]:
            c = m["source_comment"]
            o.append("- **Module comment in source:** %s" % (c if len(c) <= 400 else c[:400].rsplit(" ", 1)[0] + " [...]"))
        ns = (" Namespace `%s`." % m["module_namespace"]) if m["module_namespace"] else ""
        o.append("- **Kind:** %s, %s.%s Area: %s. Wave: %s." % (
            m["kind"], m["language"], ns, dict((a, b) for a, b, _ in AREAS)[m["area"]],
            m["wave"] or "none (not reachable from an entry point)"))
        l = m["lines"]
        o.append("- **Lines:** %d total (%d code, %d comment, %d blank)." % (l["total"], l["code"], l["comment"], l["blank"]))
        pub = [x for x in m["functions"] if not x["private"]]
        prv = [x for x in m["functions"] if x["private"]]
        fmt = lambda fs: ", ".join("`%s#%d` (L%d)" % (x["name"], x["arity"], x["line"]) for x in fs)
        o.append("- **Public functions (%d):** %s" % (len(pub), fmt(pub) if pub else "none"))
        if prv:
            o.append("- **Private functions (%d):** %s" % (len(prv), fmt(prv)))
        if m["variables"]:
            ext = [v["name"] for v in m["variables"] if v["external"]]
            o.append("- **Module variables (%d):** %s%s" % (len(m["variables"]), ", ".join("`$%s`" % v["name"] for v in m["variables"]),
                                                        ("; external: " + ", ".join("`$%s`" % x for x in ext)) if ext else ""))
        if m.get("entry_name") and m["kind"] != "main-module":
            meta = m.get("rest_metadata")
            methods = ", ".join(m.get("rest_methods") or []) or "none found"
            o.append("- **REST:** `%s` `%s`; methods implemented: %s." % (
                "transform" if m["kind"] == "rest-transform" else "resource", m["rest_name"], methods))
            if meta:
                for meth in meta["methods"]:
                    params = ", ".join("`%s` (%s)" % (p["name"], p["type"]) for p in meth["params"]) or "no parameters declared"
                    o.append("  - metadata `%s`: %s" % (meth["name"], params))
            else:
                o.append("  - no metadata file under `services/metadata/`.")
        o.append("- **Callers (%d):** %s" % (len(m["callers"]), ", ".join(code(c) for c in m["callers"]) or "none in `src/main`"))
        if m["depends_on"]:
            o.append("- **Callees (%d):**" % len(m["depends_on"]))
            for t in m["depends_on"]:
                bits = []
                if t in m["callees"]:
                    bits.append("calls " + ", ".join("`%s`" % x for x in m["callees"][t]))
                if t in m["variable_refs"]:
                    bits.append("reads " + ", ".join("`$%s`" % x for x in m["variable_refs"][t]))
                if t in m["imports_without_calls"]:
                    bits.append("imported, no static call found" + (" (functions looked up by name at run time)" if t in m["lookup_by_name_imports"] else ""))
                if t in m["path_string_refs"]:
                    bits.append("named by module path string at line " + ", ".join(map(str, m["path_string_refs"][t])))
                o.append("  - %s: %s" % (code(t), "; ".join(bits)))
        else:
            o.append("- **Callees (0):** none in `src/main`")
        if m["builtins"]:
            groups = defaultdict(list)
            for k, v in m["builtins"].items():
                groups[k.split(":")[0]].append("`%s`×%d" % (k, len(v)))
            o.append("- **MarkLogic-only functions called (%d calls, %d distinct):**" % (m["builtin_call_count"], m["builtin_distinct"]))
            for p in sorted(groups):
                o.append("  - %s" % ", ".join(groups[p]))
        else:
            o.append("- **MarkLogic-only functions called:** none")
        if m["builtin_name_refs"]:
            o.append("- **MarkLogic-only functions named in a QName string (not a direct call):** %s"
                     % ", ".join("`%s`" % k for k in m["builtin_name_refs"]))
        if m["marklogic_libraries"]:
            o.append("- **MarkLogic library modules imported:** %s" % ", ".join("`%s`" % x for x in m["marklogic_libraries"]))
        if m["markers"]:
            desc = dict((k, v[0]) for k, v in list(analyze.XQY_MARKERS.items()) + list(analyze.SJS_MARKERS.items()))
            o.append("- **Other MarkLogic-only constructs:**")
            for k, lines in sorted(m["markers"].items()):
                o.append("  - %s ×%d" % (desc[k], len(lines)))
        if m["dynamic_dispatch"]:
            o.append("- **Run-time dispatch sites:** %s" % ", ".join("`%s` L%d" % (k, l) for k, l in m["dynamic_dispatch"]))
        if m["unresolved_calls"]:
            o.append("- **Calls the script could not resolve:** %s" % ", ".join("`%s`" % k for k in m["unresolved_calls"]))
        cov = m["test_coverage"]
        if cov["suites"]:
            parts = []
            for s, kinds in cov["suites"].items():
                how = ", ".join({"import": "imports it", "rest": "calls it over REST", "path": "names its path"}[k] for k in ("import", "rest", "path") if k in kinds)
                parts.append("`%s` (%s)" % (s, how))
            o.append("- **Tests (%s):** %s" % (cov_label(m), "; ".join(parts)))
        else:
            o.append("- **Tests:** %s" % {"transitive-only": "indirect only: no suite imports or calls it, but it is reachable from a module a suite does reach.",
                                          "none": "none: no suite imports it, calls it over REST, names it, or reaches it through the static call graph."}[cov["level"]])
        if not m.get("entry_name") and m["public_function_names"]:
            un = [n for n in m["public_function_names"] if n not in m["public_functions_called_by_tests"]]
            o.append("- **Public function names called directly by a test:** %d of %d%s" % (
                len(m["public_function_names"]) - len(un), len(m["public_function_names"]),
                ("; not called directly: " + ", ".join("`%s`" % n for n in un)) if un else ""))
        o.append("")
    cfg = model["config"]
    o.append("## Configuration under `src/main`\n")
    o.append("%d non-code files.\n" % f["n_config_files"])
    o.append(table(["File", "Lines"], [["`%s`" % x["path"], x["lines"]] for x in cfg["files"]]))
    o.append("\n### Database and index configuration (`src/main/ml-config`)\n")
    if cfg["range_element_indexes"]:
        o.append(table(["File", "Index type", "Local name", "Namespace", "Scalar type", "Collation", "Positions", "Invalid values"],
                       [["`%s`" % i["file"], "range-element-index", "`%s`" % i.get("localname"), "`%s`" % (i.get("namespace-uri") or "(none)"),
                         i.get("scalar-type"), "`%s`" % i.get("collation"), i.get("range-value-positions"), i.get("invalid-values")]
                        for i in cfg["range_element_indexes"]]))
    o.append("")
    o.append(table(["File", "Setting", "Value"],
                   [["`%s`" % s["file"], "`%s`" % s["setting"], "`%s`" % json.dumps(s["value"])] for s in cfg["database_settings"] + cfg["rest_api"]]))
    o.append("\nValues written `%%NAME%%` are ml-gradle tokens filled in at deploy time; their values are not in `src/main`.\n")
    o.append("### REST API properties (`rest-properties.json`)\n")
    o.append(table(["Property", "Value"], [["`%s`" % k, "`%s`" % json.dumps(v)] for k, v in cfg["rest_properties"].items()]))
    o.append("\n### Search options (`options/`)\n")
    for s in cfg["search_options"]:
        o.append("- `%s`: elements %s; collections named: %s" % (s["file"], ", ".join("`%s`" % e for e in s["elements"]),
                                                                 ", ".join("`%s`" % c for c in s["collections"]) or "none"))
    o.append("\n### REST resource metadata (`services/metadata/`)\n")
    names = {m["rest_name"] for m in ms if m["kind"] == "rest-resource"}
    o.append(table(["Resource", "Title", "Methods and parameters", "Has module"],
                   [["`%s`" % r["resource"], r["title"],
                     "; ".join("%s(%s)" % (x["name"], ", ".join(p["name"] or "?" for p in x["params"])) for x in r["methods"]) or "none",
                     "yes" if r["resource"] in names else "no"] for r in cfg["rest_metadata"]]))
    without = sorted(names - {r["resource"] for r in cfg["rest_metadata"]})
    o.append("\nResources with a module but no metadata file: %s.\n" % (", ".join("`%s`" % n for n in without) or "none"))
    o.append("### Triggers\n")
    o.append("Trigger definitions under `src/main/ml-config`: %d. The trigger main module `%s` is shipped, but nothing in `src/main` installs a trigger for it.\n"
             % (f["n_triggers_src_main"], "root/com.marklogic.smart-mastering/match-and-merge-trigger.xqy"))
    if cfg["trigger_definitions_elsewhere"]:
        o.append("Trigger definitions elsewhere in the checkout that point at a module of this repo (%d, examples only):\n" % f["n_triggers_examples"])
        o.append(table(["File", "Module", "Event", "When"], [["`%s`" % t["file"], "`%s`" % t["module"], t["update_kind"], t["when"]] for t in cfg["trigger_definitions_elsewhere"]]))
    o.append("")
    return "\n".join(o)


def render_mapping(model, f):
    rules, usage = model["rules"], model["usage"]
    o = [GENERATED, "# MarkLogic feature to target mapping\n"]
    o.append("Each row is one MarkLogic feature found in `src/main` and what replaces it in a Java service tier on PostgreSQL and OpenSearch. "
             "*Uses* counts occurrences found by the script (calls, syntax markers, library imports); *Modules* is how many modules use it. "
             "The replacement text is a hand-written recommendation kept in `tools/feature_map.json`; the usage numbers are generated.\n")
    o.append(table(["Verdict", "Features", "Uses in code"],
                   [[VERDICT_LABEL[v], f["n_rules_" + v], f["n_uses_" + v]] for v in VERDICTS]))
    o.append("\n- **Direct**: a like-for-like library or SQL feature exists.\n- **Rework**: an equivalent exists, but behaviour has to be rebuilt and proven with tests.\n- **RISK**: no clean equivalent; needs a design decision or changes a contract.\n")

    def used(r):
        u = usage[r["id"]]
        bits = []
        if u["uses"]:
            bits.append(str(u["uses"]))
        if u["named_only"]:
            bits.append("%d named only" % u["named_only"])
        if sum(u["config"].values()) or (u["config"] and not bits):
            bits.append("%d in config" % sum(u["config"].values()))
        return ", ".join(bits) or "0"

    o.append("## Risks: features with no clean equivalent\n")
    for r in sorted((r for r in rules if r["verdict"] == "risk"), key=lambda r: -usage[r["id"]]["uses"]):
        u = usage[r["id"]]
        o.append("### %s\n" % r["feature"])
        o.append("- **Uses:** %s, in %s." % (used(r), plural(len(u["modules"]), "module")))
        top = sorted(u["modules"].items(), key=lambda x: (-x[1], x[0]))[:5]
        if top:
            o.append("- **Where (top):** %s" % ", ".join("%s (%d)" % (code(p), n) for p, n in top))
        o.append("- **Replacement (%s):** %s" % (r["tier"], r["replacement"]))
        o.append("- **Why it is a risk:** %s\n" % r["note"])
    o.append("## Full mapping\n")
    groups = []
    for r in rules:
        if r["group"] not in groups:
            groups.append(r["group"])
    for g in groups:
        o.append("### %s\n" % g)
        rows = []
        for r in rules:
            if r["group"] != g:
                continue
            u = usage[r["id"]]
            rows.append([r["feature"], used(r), len(u["modules"]), r["tier"], r["replacement"],
                         "**RISK**" if r["verdict"] == "risk" else VERDICT_LABEL[r["verdict"]], r["note"]])
        o.append(table(["MarkLogic feature", "Uses", "Modules", "Target", "Replacement", "Verdict", "Note"], rows))
        o.append("")
    o.append("## Every MarkLogic-only token found, and the row it maps to\n")
    o.append("The script fails if a token found in the code matches no row, so this list is complete for what the script can see. "
             "*Calls* are direct calls or `name#arity` references; *Named* are functions that appear only inside a QName string.\n")
    rid = {r["id"]: r["feature"] for r in rules}
    tok_calls, tok_named, tok_mods = Counter(), Counter(), defaultdict(set)
    for m in model["modules"]:
        for t, n in m["tokens"].items():
            tok_calls[t] += n
            tok_mods[t].add(m["path"])
        for t, n in m["named_tokens"].items():
            tok_named[t] += n
            tok_mods[t].add(m["path"])
    for t, n in model["config_tokens"].items():
        tok_calls[t] += n
    desc = dict((k, v[0]) for k, v in list(analyze.XQY_MARKERS.items()) + list(analyze.SJS_MARKERS.items()))
    rows = []
    for t in sorted(model["token_rule"]):
        label = "`%s`" % t if t not in desc else "%s" % desc[t]
        rows.append([label, tok_calls[t], tok_named[t], len(tok_mods[t]), rid[model["token_rule"][t]]])
    o.append(table(["Token", "Calls / occurrences", "Named", "Modules", "Maps to"], rows))
    o.append("")
    return "\n".join(o)


def mermaid_module_graph(model, skip):
    ms = model["modules"]
    o = ["```mermaid", "flowchart LR"]
    for a, label, _ in AREAS:
        members = [m for m in ms if m["area"] == a and m["path"] not in skip]
        if not members:
            continue
        o.append('  subgraph %s["%s"]' % (a, label))
        for m in members:
            o.append('    %s["%s"]' % (node_id(m["path"]), os.path.basename(m["path"]) if a != "rest" else os.path.splitext(os.path.basename(m["path"]))[0]))
        o.append("  end")
    for m in ms:
        if m["path"] in skip:
            continue
        for t in m["depends_on"]:
            if t in skip:
                continue
            static = t in m["callees"] or t in m["variable_refs"]
            o.append("  %s %s %s" % (node_id(m["path"]), "-->" if static else "-.->", node_id(t)))
    o.append("```")
    return "\n".join(o)


def mermaid_area_graph(model):
    ms = model["modules"]
    edges = Counter()
    for m in ms:
        for t in m["depends_on"]:
            a, b = m["area"], model["by_path"][t]["area"]
            if a != b:
                edges[(a, b)] += 1
    o = ["```mermaid", "flowchart TD"]
    for a, label, _ in AREAS:
        members = [m for m in ms if m["area"] == a]
        o.append('  %s["%s<br/>%s, %d lines"]' % (a, label, plural(len(members), "module"), sum(m["lines"]["total"] for m in members)))
    for (a, b), n in sorted(edges.items()):
        o.append("  %s -->|%d| %s" % (a, n, b))
    o.append("```")
    return "\n".join(o)


def render_dependencies(model, f):
    ms = model["modules"]
    by = model["by_path"]
    hub = max(ms, key=lambda m: len(m["callers"]))
    o = [GENERATED, "# Dependency graph\n"]
    o.append("%d modules, %d module-to-module dependencies. A solid arrow is a resolved function call or variable reference; "
             "a dotted arrow is an import with no static call, or a module named by its path in a string.\n"
             % (f["n_modules"], f["n_edges"]))
    o.append("## By area\n")
    o.append("Edge labels are the number of module-to-module dependencies between two areas.\n")
    o.append(mermaid_area_graph(model))
    o.append("\n## By module\n")
    o.append("%s is left out of this diagram because %d of the %d modules depend on it; drawing those arrows hides everything else.\n"
             % (code(hub["path"]), len(hub["callers"]), f["n_modules"]))
    o.append(mermaid_module_graph(model, {hub["path"]}))
    o.append("\n## Import cycles\n")
    if model["cycles"]:
        o.append("%s (%d modules). Modules in a cycle cannot be ported one at a time against the old code; they move together or the cycle is cut first.\n"
                 % (plural(len(model["cycles"]), "strongly connected group"), f["n_cycle_modules"]))
        for i, c in enumerate(model["cycles"], 1):
            o.append("%d. %s (%d lines)" % (i, ", ".join(code(p) for p in c), sum(by[p]["lines"]["total"] for p in c)))
            back = [(p, t) for p in c for t in by[p]["depends_on"] if t in c]
            o.append("   - edges inside the group: %s" % "; ".join("%s → %s" % (os.path.basename(a), os.path.basename(b)) for a, b in back))
    else:
        o.append("None.")
    o.append("\n## Fan-in and fan-out\n")
    o.append(table(["Module", "Callers (fan-in)", "Callees (fan-out)", "Lines"],
                   [[code(m["path"]), len(m["callers"]), len(m["depends_on"]), m["lines"]["total"]]
                    for m in sorted(ms, key=lambda m: (-len(m["callers"]), -len(m["depends_on"]), m["path"]))]))
    o.append("\n## Edges the static graph cannot see: run-time dispatch\n")
    o.append("%d call sites in %s pick the function to run from data (options documents, request parameters, annotations). "
             "The callee of each is unknown to this script.\n" % (f["n_dynamic_sites"], plural(f["n_dynamic_modules"], "module")))
    rows = []
    for m in ms:
        if m["dynamic_dispatch"]:
            c = Counter(k for k, _ in m["dynamic_dispatch"])
            rows.append([code(m["path"]), ", ".join("`%s`×%d" % (k, n) for k, n in sorted(c.items())),
                         ", ".join("L%d" % l for _, l in sorted(m["dynamic_dispatch"], key=lambda x: x[1]))])
    o.append(table(["Module", "Dispatch functions", "Lines"], rows))
    o.append("\n## Modules with no caller in `src/main`\n")
    lone = [m for m in ms if not m["callers"] and not m.get("entry_name")]
    o.append("Entry points (REST resources, transforms, the trigger module) have no caller by design. These %s are not entry points and still have no caller:\n" % plural(len(lone), "library module"))
    for m in lone:
        o.append("- %s: %s" % (code(m["path"]), m["purpose"]))
    o.append("\n## Unresolved\n")
    o.append("Imports the script could not resolve to a file: %d. Prefixed calls it could not resolve: %d.\n" % (f["n_unresolved_imports"], f["n_unresolved_calls"]))
    for m in ms:
        for i in m["imports"]:
            if i["unresolved"]:
                o.append("- %s imports `%s` (not found)" % (code(m["path"]), i["at"]))
        for k, lines in m["unresolved_calls"].items():
            o.append("- %s calls `%s` at line %s" % (code(m["path"]), k, ", ".join(map(str, lines))))
    o.append("")
    return "\n".join(o)


def mermaid_waves(model):
    o = ["```mermaid", "flowchart TD"]
    for w in model["waves"]:
        eps = "<br/>".join(w["entry_points"]) or "no endpoint"
        lines = sum(model["by_path"][p]["lines"]["total"] for p in w["modules_first_needed"])
        o.append('  %s["%s %s<br/>%s<br/>%s first needed, %d lines"]'
                 % (w["id"], w["id"], w["title"], eps, plural(len(w["modules_first_needed"]), "module"), lines))
    ids = [w["id"] for w in model["waves"]]
    for a, b in zip(ids, ids[1:]):
        o.append("  %s --> %s" % (a, b))
    o.append("```")
    return "\n".join(o)


def wave_rows(model):
    rows = []
    for w in model["waves"]:
        mods = [model["by_path"][p] for p in w["modules_first_needed"]]
        risk = Counter()
        for m in mods:
            for rid, n in m["rules"].items():
                risk[rid] += n
        verdict = {r["id"]: r["verdict"] for r in model["rules"]}
        nrisk = sum(n for rid, n in risk.items() if verdict[rid] == "risk")
        eps = [model["by_path"][model["entries"][e]] for e in w["entry_points"]]
        tested = sum(m["test_coverage"]["level"] == "direct" for m in eps)
        rows.append({"wave": w, "mods": mods, "lines": sum(m["lines"]["total"] for m in mods),
                     "functions": len(w["functions_first_needed"]), "risk_uses": nrisk,
                     "risk_rules": sorted(rid for rid, n in risk.items() if verdict[rid] == "risk" and n),
                     "eps": eps, "eps_tested": tested,
                     "cov": Counter(m["test_coverage"]["level"] for m in mods)})
    return rows


def render_waves(model, f):
    ms, by = model["modules"], model["by_path"]
    rid = {r["id"]: r["feature"] for r in model["rules"]}
    o = [GENERATED, "# Wave plan and test coverage\n"]
    o.append("Waves are assigned by hand per entry point in `tools/waves.json`. Everything else on this page is derived: "
             "for each entry point the script follows resolved calls function by function, and a module (or function) belongs to the "
             "first wave whose entry points reach it.\n")
    o.append(mermaid_waves(model))
    o.append("")
    rows = wave_rows(model)
    o.append(table(["Wave", "Entry points", "Entry points with a REST test", "Modules first needed", "Their lines", "Functions first needed", "Uses of RISK features in those modules"],
                   [[r["wave"]["id"] + " " + r["wave"]["title"], len(r["eps"]), "%d of %d" % (r["eps_tested"], len(r["eps"])),
                     len(r["mods"]), r["lines"], r["functions"], r["risk_uses"]] for r in rows]))
    o.append("\nA module's lines are counted once, in the wave that first needs it, even when only some of its functions are needed then. "
             "The per-wave function lists below show the split.\n")
    for r in rows:
        w = r["wave"]
        o.append("## %s: %s\n" % (w["id"], w["title"]))
        o.append("**Why here:** %s\n" % w["why"])
        if r["eps"]:
            o.append(table(["Entry point", "Kind", "Methods", "Lines", "Modules it reaches", "Suites that call it over REST"],
                           [["`%s`" % m["entry_name"], m["kind"], ", ".join(m.get("rest_methods") or []) or "-", m["lines"]["total"],
                             len(model["reach"][m["entry_name"]]) - 1,
                             ", ".join("`%s`" % s for s, k in m["test_coverage"]["suites"].items() if "rest" in k) or "**none**"] for m in r["eps"]]))
            o.append("")
        if r["mods"]:
            o.append("Modules first needed in this wave:\n")
            trs = []
            for m in r["mods"]:
                names = sorted(n for n, wid in m["function_waves"].items() if wid == w["id"])
                later = sorted({wid for wid in m["function_waves"].values() if wid and wid != w["id"]})
                never = sum(wid is None for wid in m["function_waves"].values())
                trs.append([code(m["path"]), m["lines"]["total"], "%d of %d" % (len(names), len(m["function_waves"])),
                            ", ".join(later) or "-", never, cov_label(m),
                            ", ".join("`%s`" % s for s in m["test_coverage"]["suites"]) or "-"])
            o.append(table(["Module", "Lines", "Function names needed now", "Rest needed in", "Never reached from an entry point", "Tests", "Suites"], trs))
            o.append("")
        partial = []
        for m in ms:
            if m["wave"] and m["wave"] != w["id"]:
                names = sorted(n for n, wid in m["function_waves"].items() if wid == w["id"])
                if names:
                    partial.append("%s: %s" % (code(m["path"]), ", ".join("`%s`" % n for n in names)))
        if partial:
            o.append("Functions first needed in this wave from modules started in an earlier wave:\n")
            o.extend("- " + p for p in partial)
            o.append("")
        if r["risk_rules"]:
            o.append("RISK features used by the modules first needed here: %s.\n" % "; ".join(rid[x] for x in r["risk_rules"]))
    un = [m for m in ms if m["wave"] is None]
    o.append("## Modules no entry point reaches\n")
    o.append("%s. They are not on any REST or trigger path the script can follow, so they have no wave. Decide for each whether it is dead, "
             "reached only through run-time dispatch, or part of the library API that other applications import.\n" % plural(len(un), "module"))
    o.append(table(["Module", "Lines", "Callers in src/main", "Tests", "Purpose"],
                   [[code(m["path"]), m["lines"]["total"], len(m["callers"]), cov_label(m), m["purpose"]] for m in un]))
    o.append("\n## Test coverage\n")
    o.append("The suites are `marklogic-unit-test` suites that run inside MarkLogic. The script did not run them; it reads which modules each suite imports, "
             "calls over REST (`/v1/resources/<name>`), or names by module path. That is reach, not line coverage.\n")
    o.append(table(["Level", "Meaning", "Modules"], [
        ["direct", "a suite imports the module or calls its REST endpoint", f["n_cov_direct"]],
        ["named in test data", "a suite only names the module path (for example in options)", f["n_cov_path_reference"]],
        ["indirect only", "no suite touches it, but a module that a suite touches depends on it", f["n_cov_transitive_only"]],
        ["none", "not reached at all", f["n_cov_none"]]]))
    o.append("\n### Suites\n")
    reach = defaultdict(set)
    for m in ms:
        for s in m["test_coverage"]["suites"]:
            reach[s].add(m["path"])
    o.append(table(["Suite", "Files", "Test files", "Support files", "Data files", "Modules it reaches directly"],
                   [["`%s`" % s["name"], s["files"], len(s["test_files"]), s["support_files"], s["data_files"],
                     ", ".join(code(p) for p in sorted(reach[s["name"]])) or "none"] for s in model["suites"].values()]))
    o.append("\n### Coverage by module\n")
    o.append(table(["Module", "Wave", "Tests", "Suites (how)", "Public function names called directly by a test"],
                   [[code(m["path"]), m["wave"] or "-", cov_label(m),
                     "; ".join("`%s` (%s)" % (s, "+".join(k)) for s, k in m["test_coverage"]["suites"].items()) or "-",
                     "-" if m.get("entry_name") or not m["public_function_names"] else "%d of %d" % (len(m["public_functions_called_by_tests"]), len(m["public_function_names"]))]
                    for m in ms]))
    o.append("\n### Modules with no coverage\n")
    for m in ms:
        if m["test_coverage"]["level"] == "none":
            o.append("- %s (%s, wave %s)" % (code(m["path"]), m["kind"], m["wave"] or "none"))
    o.append("\n### Modules with indirect coverage only\n")
    for m in ms:
        if m["test_coverage"]["level"] == "transitive-only":
            o.append("- %s (%d lines, wave %s)" % (code(m["path"]), m["lines"]["total"], m["wave"] or "none"))
    o.append("")
    return "\n".join(o)


def blocks(model, f):
    rules, usage = model["rules"], model["usage"]
    b = {}
    b["area_graph"] = mermaid_area_graph(model)
    b["wave_graph"] = mermaid_waves(model)
    b["prefix_table"] = table(["Prefix", "Calls", "Distinct functions"],
                              [["`%s:`" % p, n, f["_distinct_by_prefix"][p]] for p, n in sorted(f["_by_prefix"].items(), key=lambda x: (-x[1], x[0]))])
    b["kind_table"] = table(["Kind", "Modules", "Lines"],
                            [[k, sum(m["kind"] == k for m in model["modules"]), sum(m["lines"]["total"] for m in model["modules"] if m["kind"] == k)]
                             for k in ("rest-resource", "rest-transform", "main-module", "library", "vendored-library")])
    b["verdict_table"] = table(["Verdict", "Features", "Uses in code"], [[VERDICT_LABEL[v], f["n_rules_" + v], f["n_uses_" + v]] for v in VERDICTS])
    b["risk_list"] = "\n".join("- **%s** %s in %s. %s" % (
        r["feature"] + ".", ("Used %d times" % usage[r["id"]]["uses"]) if usage[r["id"]]["uses"]
        else ("Never called; %d names listed" % usage[r["id"]]["named_only"]),
        plural(len(usage[r["id"]]["modules"]), "module"), r["note"])
        for r in sorted((r for r in rules if r["verdict"] == "risk"), key=lambda r: -usage[r["id"]]["uses"]))
    rows = wave_rows(model)
    b["wave_table"] = table(["Wave", "Entry points", "With a REST test", "Modules first needed", "Their lines", "Uses of RISK features", "Why here"],
                            [[r["wave"]["id"] + " " + r["wave"]["title"], ", ".join("`%s`" % e for e in r["wave"]["entry_points"]) or "none",
                              "%d of %d" % (r["eps_tested"], len(r["eps"])), len(r["mods"]), r["lines"], r["risk_uses"], r["wave"]["why"]] for r in rows])
    b["coverage_table"] = table(["Test reach", "Modules"], [["direct (imported or called over REST by a suite)", f["n_cov_direct"]],
                                                              ["named in test data only", f["n_cov_path_reference"]],
                                                              ["indirect only", f["n_cov_transitive_only"]], ["none", f["n_cov_none"]]])
    b["untested_entry_points"] = ", ".join("`%s`" % m["entry_name"] for m in model["modules"]
                                           if m.get("entry_name") and m["test_coverage"]["level"] != "direct")
    b["no_coverage_modules"] = ", ".join(code(m["path"]) for m in model["modules"] if m["test_coverage"]["level"] == "none" and not m.get("entry_name")) or "none"
    b["cycle_list"] = "\n".join("  - %s" % ", ".join(code(p) for p in c) for c in model["cycles"]) or "  - none"
    return b


def render_readme(model, f):
    tpl = open(os.path.join(HERE, "README.template.md"), encoding="utf-8").read()
    # Rule: no hand-typed numbers in the README. Outside placeholders, code spans, links and
    # Mermaid/code fences the template may not contain digits.
    bare = re.sub(r"```.*?```", "", tpl, flags=re.S)
    bare = re.sub(r"\{\{[^}]+\}\}|`[^`]*`|\]\([^)]*\)", "", bare)
    bad = [l for l in bare.splitlines() if re.search(r"\d", l)]
    if bad:
        fail("README.template.md has hand-typed digits outside placeholders: %r" % bad[:3])
    b = blocks(model, f)

    def sub(m):
        key = m.group(1).strip()
        if key.startswith("block:"):
            if key[6:] not in b:
                fail("README.template.md: unknown block " + key)
            return b[key[6:]]
        if key not in f or key.startswith("_"):
            fail("README.template.md: unknown placeholder " + key)
        return str(f[key])
    return GENERATED.replace("Do not edit by hand; edit the tool or its input files",
                             "Do not edit by hand; edit tools/README.template.md") + re.sub(r"\{\{([^}]+)\}\}", sub, tpl)


def export_json(model, f):
    def clean(m):
        d = {k: v for k, v in m.items() if not k.startswith("_") and k not in ("prefixes", "rules")}
        d["functions"] = [{k: v for k, v in fn.items() if not k.startswith("_")} for fn in m["functions"]]
        d["dynamic_dispatch"] = [{"function": k, "line": l} for k, l in m["dynamic_dispatch"]]
        d["mapping_rows"] = m["rules"]
        return d
    rules = []
    for r in model["rules"]:
        u = model["usage"][r["id"]]
        rules.append({"id": r["id"], "group": r["group"], "feature": r["feature"], "target": r["tier"],
                      "replacement": r["replacement"], "verdict": r["verdict"], "note": r["note"],
                      "uses": u["uses"], "named_only": u["named_only"], "config": dict(u["config"]),
                      "tokens": dict(sorted(u["tokens"].items())), "named_tokens": dict(sorted(u["named"].items())),
                      "modules": dict(sorted(u["modules"].items()))})
    return json.dumps({
        "generated_by": "docs/migration/tools/inventory.py",
        "totals": {k: v for k, v in sorted(f.items()) if not k.startswith("_")},
        "calls_by_prefix": dict(sorted(f["_by_prefix"].items())),
        "modules": [clean(m) for m in model["modules"]],
        "config": model["config"],
        "feature_mapping": rules,
        "token_to_mapping_row": model["token_rule"],
        "import_cycles": model["cycles"],
        "suites": list(model["suites"].values()),
        "waves": model["waves"],
        "entry_point_reach": model["reach"],
    }, indent=1, sort_keys=False) + "\n"


def main():
    model = build()
    f = facts(model)
    outputs = {
        "INVENTORY.md": render_inventory(model, f),
        "FEATURE-MAPPING.md": render_mapping(model, f),
        "DEPENDENCIES.md": render_dependencies(model, f),
        "WAVE-PLAN.md": render_waves(model, f),
        "README.md": render_readme(model, f),
        "inventory.json": export_json(model, f),
    }
    check = "--check" in sys.argv[1:]
    stale = []
    for name, text in outputs.items():
        if not text.endswith("\n"):
            text += "\n"
        path = os.path.join(OUT, name)
        old = open(path, encoding="utf-8").read() if os.path.exists(path) else None
        if old != text:
            stale.append(name)
            if not check:
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write(text)
    if check:
        if stale:
            sys.exit("out of date: " + ", ".join(stale))
        print("up to date: " + ", ".join(outputs))
    else:
        print("wrote %d files under docs/migration (%d changed): %d modules, %d lines, %d MarkLogic-only calls"
              % (len(outputs), len(stale), f["n_modules"], f["n_lines"], f["n_builtin_calls"]))


if __name__ == "__main__":
    main()
