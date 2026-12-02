"""Static analysis of the MarkLogic modules under src/main and the test suites.

Standard library only. Imported by inventory.py; holds no rendering code.
Everything here is lexical (regular expressions over comment-stripped source),
not a real XQuery or JavaScript parser. Known limits are listed in
README.md under "What the script cannot determine".
"""
import json
import os
import re
import xml.etree.ElementTree as ET
from collections import defaultdict

MAIN = "src/main"
MODULES_ROOT = "src/main/ml-modules/root"
SERVICES = "src/main/ml-modules/services"
TRANSFORMS = "src/main/ml-modules/transforms"
SUITES = "src/test/ml-modules/root/test/suites"
TEST_ROOT = "src/test/ml-modules/root"
EXAMPLES = "examples"

# Prefixes MarkLogic predeclares in the 1.0-ml dialect (no import needed).
PREDECLARED = {
    "xdmp": "http://marklogic.com/xdmp",
    "cts": "http://marklogic.com/cts",
    "map": "http://marklogic.com/xdmp/map",
    "json": "http://marklogic.com/xdmp/json",
    "sem": "http://marklogic.com/semantics",
    "spell": "http://marklogic.com/xdmp/spell",
    "sec": "http://marklogic.com/xdmp/security",
    "prof": "http://marklogic.com/xdmp/profile",
    "dbg": "http://marklogic.com/xdmp/debug",
    "lock": "http://marklogic.com/xdmp/lock",
    "prop": "http://marklogic.com/xdmp/property",
    "math": "http://marklogic.com/xdmp/math",
    "fn": "http://www.w3.org/2005/xpath-functions",
    "xs": "http://www.w3.org/2001/XMLSchema",
    "error": "http://marklogic.com/xdmp/error",
    "local": "http://www.w3.org/2005/xquery-local-functions",
}
STANDARD_NS = {
    "http://www.w3.org/2005/xpath-functions",
    "http://www.w3.org/2001/XMLSchema",
    "http://www.w3.org/2005/xquery-local-functions",
}
# fn: functions that are standard XQuery but read the MarkLogic database.
FN_DATABASE_BOUND = {"doc", "doc-available", "collection", "document-uri", "base-uri"}
SJS_GLOBALS = ("cts", "xdmp", "fn", "sem", "json", "map", "spell", "thsr", "sec", "admin")

NAME = r"[A-Za-z_][\w.-]*"
RE_CALL = re.compile(r"(?<![\w:$.#-])(%s):(%s)\s*\(" % (NAME, NAME))
RE_FREF = re.compile(r"(?<![\w:$.-])(%s):(%s)#(\d+)" % (NAME, NAME))
RE_QNAME_STR = re.compile(r"QName\(\s*[\"'](%s):(%s)[\"']\s*\)" % (NAME, NAME))
RE_MODULE_NS = re.compile(r"(?m)^\s*module\s+namespace\s+(%s)\s*=\s*[\"']([^\"']*)[\"']" % NAME)
RE_DECL_NS = re.compile(r"\bdeclare\s+namespace\s+(%s)\s*=\s*[\"']([^\"']*)[\"']" % NAME)
RE_IMPORT = re.compile(
    r"\bimport\s+module\s+namespace\s+(%s)\s*=\s*[\"']([^\"']*)[\"']\s*(?:at\s+((?:[\"'][^\"']*[\"']\s*,?\s*)+))?;" % NAME)
RE_FUNC = re.compile(
    r"\bdeclare\s+((?:%%[\w:.-]+(?:\((?:[^()\"']|\"[^\"]*\"|'[^']*')*\))?\s*)*)(private\s+)?function\s+((?:%s:)?%s)\s*\(" % (NAME, NAME))
RE_VAR = re.compile(r"\bdeclare\s+((?:%%[\w:.-]+\s+)*)(private\s+)?variable\s+\$((?:%s:)?%s)([^;]*?)(:=|external)" % (NAME, NAME))
RE_OPTION = re.compile(r"\bdeclare\s+option\s+(%s:%s)\s+[\"']([^\"']*)[\"']" % (NAME, NAME))
RE_STRING = re.compile(r"\"([^\"\n]*)\"|'([^'\n]*)'")

# Dialect and convention markers that are not function calls.
# id -> (description, regex applied to comment-stripped source)
XQY_MARKERS = {
    "syntax:1.0-ml-version": ("`xquery version \"1.0-ml\"` dialect declaration", r"xquery\s+version\s+[\"']1\.0-ml[\"']"),
    "syntax:declare-option-xdmp": ("`declare option xdmp:*`", r"declare\s+option\s+xdmp:"),
    "syntax:try-catch-1.0-ml": ("1.0-ml `try {} catch ($e) {}`", r"\bcatch\s*\(\s*\$"),
    "syntax:json-node-constructor-or-test": ("JSON node constructors/tests (`object-node`, `array-node`, `number-node`, `boolean-node`, `null-node`)", r"\b(?:object|array|number|boolean|null)-node\b"),
    "syntax:cts-element-literal": ("serialized `<cts:...>` query or reference elements", r"<cts:[\w-]+"),
    "syntax:cts-type": ("`cts:*` used as a type or node test (no call)", r"\bcts:[\w-]+\b(?!\s*\(|[\w-])"),
    "syntax:map-map-type": ("`map:map` used as a type", r"\bmap:map\b(?!\s*\()"),
    "syntax:xdmp-function-type": ("`xdmp:function` used as a type", r"\binstance\s+of\s+xdmp:function\b"),
    "syntax:xdmp-eval-options-node": ("`<options xmlns=\"xdmp:eval\">` (transaction/isolation options)", r"xmlns\s*=\s*[\"']xdmp:eval[\"']"),
    "syntax:marklogic-collation-uri": ("MarkLogic collation URI `http://marklogic.com/collation/...`", r"http://marklogic\.com/collation/"),
    "state:module-level-map": ("module-level `map:map()` variable (mutable per-request cache/state)", r"\bdeclare\s+(?:%[\w:.-]+\s+)*(?:private\s+)?variable\s+\$[\w:.-]+[^;]*?:=\s*map:map\(\)"),
    "state:xdmp-set": ("`xdmp:set` mutation of a variable", r"\bxdmp:set\s*\("),
    "rest:resource-namespace": ("REST resource extension namespace `http://marklogic.com/rest-api/resource/<name>`", r"http://marklogic\.com/rest-api/resource/"),
    "rest:transform-namespace": ("REST transform namespace `http://marklogic.com/rest-api/transform/<name>`", r"http://marklogic\.com/rest-api/transform/"),
    "rest:rapi-transaction-mode": ("`%rapi:transaction-mode(...)` annotation", r"%rapi:transaction-mode"),
    "rest:context-output-map": ("REST `$context` map writes (`output-type` / `output-types` / `output-status`)", r"[\"']output-(?:types?|status)[\"']"),
    "rest:RESTAPI-SRVEXERR": ("`fn:error((), \"RESTAPI-SRVEXERR\", ...)` error convention", r"RESTAPI-SRVEXERR"),
    "trigger:external-uri-variable": ("trigger module convention `declare variable $trgr:uri external`", r"\$trgr:uri\b[^;]*\bexternal\b"),
    "annotation:custom-function-annotation": ("custom function annotation read back with `xdmp:annotation` (`%algorithms:*`)", r"%algorithms:[\w-]+"),
    "sparql:inline-query-string": ("inline SPARQL text (`SELECT`/`ASK`/`CONSTRUCT` ... `WHERE`)", r"[\"']\s*(?:PREFIX\b[^\"']*)?(?:SELECT|ASK|CONSTRUCT|DESCRIBE)\b"),
}
SJS_MARKERS = {
    "sjs:rest-exports": ("SJS REST extension export (`exports.GET/POST/PUT/DELETE`)", r"\bexports\.(?:GET|POST|PUT|DELETE)\b"),
    "sjs:transform-export": ("SJS REST transform export (`exports.transform`)", r"\bexports\.transform\b"),
    "sjs:require-xqy": ("SJS `require()` of an XQuery module", r"require\(\s*[\"'][^\"']+\.xqy[\"']\s*\)"),
    "sjs:toObject": ("`.toObject()` on a MarkLogic node", r"\.toObject\(\)"),
    "sjs:toArray": ("`.toArray()` on a MarkLogic Sequence", r"\.toArray\(\)"),
    "sjs:annotations-property": ("`$annotations` property (custom annotation convention)", r"\.\$annotations\b"),
}


def read(path):
    with open(path, encoding="utf-8", errors="replace") as fh:
        return fh.read()


def strip_xqy_comments(text):
    """Blank out (: ... :) comments (nested), keeping newlines and offsets."""
    out = []
    i, depth, n = 0, 0, len(text)
    while i < n:
        two = text[i:i + 2]
        if two == "(:" and (depth > 0 or text[i:i + 3] != "(:)"):
            depth += 1
            out.append("  ")
            i += 2
        elif two == ":)" and depth > 0:
            depth -= 1
            out.append("  ")
            i += 2
        else:
            ch = text[i]
            out.append(ch if depth == 0 or ch == "\n" else " ")
            i += 1
    return "".join(out)


def strip_js_comments(text):
    def blank(m):
        return re.sub(r"[^\n]", " ", m.group(0))
    text = re.sub(r"/\*.*?\*/", blank, text, flags=re.S)
    return re.sub(r"(?m)(?<![:\"'])//.*$", blank, text)


def line_of(text, pos):
    return text.count("\n", 0, pos) + 1


def count_lines(raw, stripped):
    total = len(raw.splitlines())
    blank = sum(1 for l in raw.splitlines() if not l.strip())
    code = sum(1 for l in stripped.splitlines() if l.strip())
    return {"total": total, "code": code, "comment": total - blank - code, "blank": blank}


def leading_comment(raw):
    """First xqdoc/plain comment that is not a licence header, as one line."""
    for m in re.finditer(r"\(:~?(.*?):\)", raw, flags=re.S):
        if re.search(r"\bdeclare\s+function\b", raw[:m.start()]):
            break
        if re.match(r"\s*declare\s+(?:%[^\s]+\s+)*(?:private\s+)?function\b", strip_xqy_comments(raw[m.end():])):
            break
        body = re.sub(r"(?m)^\s*:\s?", "", m.group(1)).strip()
        if not body or re.search(r"Copyright|Licensed under", body):
            continue
        body = re.sub(r"<[^>]+>", "", body)
        body = re.split(r"\n\s*@", body)[0]
        return re.sub(r"\s+", " ", body).strip()
    return None


def arity_of(text, open_paren):
    depth, i, params, seen = 0, open_paren, 0, False
    while i < len(text):
        ch = text[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                break
        elif ch == "," and depth == 1:
            params += 1
        elif depth == 1 and ch == "$":
            seen = True
        i += 1
    return (params + 1) if seen else 0


def resolve_at(importer, at):
    """Return (repo path or None, library path or None) for an import location."""
    if at.startswith("/MarkLogic/"):
        return None, at
    if at.startswith("/"):
        cand = os.path.normpath(os.path.join(MODULES_ROOT, at.lstrip("/")))
        if not os.path.exists(cand):
            cand = os.path.normpath(os.path.join(TEST_ROOT, at.lstrip("/")))
    else:
        cand = os.path.normpath(os.path.join(os.path.dirname(importer), at))
    return (cand if os.path.exists(cand) else None), (None if os.path.exists(cand) else at)


def classify(path):
    if path.startswith(SERVICES + "/"):
        return "rest-resource"
    if path.startswith(TRANSFORMS + "/"):
        return "rest-transform"
    if "/mlpm_modules/" in path:
        return "vendored-library"
    return "library"


def parse_xqy(path):
    raw = read(path)
    text = strip_xqy_comments(raw)
    mod = {"path": path, "language": "xquery", "lines": count_lines(raw, text),
           "source_comment": leading_comment(raw)}
    m = RE_MODULE_NS.search(text)
    mod["module_namespace"] = m.group(2) if m else None
    mod["module_prefix"] = m.group(1) if m else None
    mod["kind"] = classify(path) if m else "main-module"
    prefixes = dict(PREDECLARED)
    if m:
        prefixes[m.group(1)] = m.group(2)
    for d in RE_DECL_NS.finditer(text):
        prefixes[d.group(1)] = d.group(2)
    imports = []
    for im in RE_IMPORT.finditer(text):
        prefix, ns, ats = im.group(1), im.group(2), im.group(3) or ""
        prefixes[prefix] = ns
        locs = [a or b for a, b in RE_STRING.findall(ats)]
        for at in locs or [None]:
            repo, lib = (None, None) if at is None else resolve_at(path, at)
            imports.append({"prefix": prefix, "namespace": ns, "at": at, "resolved": repo,
                            "marklogic_library": lib if lib and lib.startswith("/MarkLogic/") else None,
                            "unresolved": bool(at) and not repo and not (lib or "").startswith("/MarkLogic/"),
                            "line": line_of(text, im.start())})
    mod["imports"] = imports
    mod["prefixes"] = prefixes
    mod["default_function_namespace"] = (re.search(
        r"declare\s+default\s+function\s+namespace\s+[\"']([^\"']*)[\"']", text) or [None, None])[1]

    funcs = []
    decl_spans = []
    for f in RE_FUNC.finditer(text):
        annotations = re.findall(r"%([\w:.-]+)", re.sub(r"\"[^\"]*\"|'[^']*'", "", f.group(1)))
        private = bool(f.group(2)) or "private" in annotations
        funcs.append({"name": f.group(3), "arity": arity_of(text, f.end() - 1),
                      "line": line_of(text, f.start()), "private": private,
                      "annotations": [a for a in annotations if a != "private"],
                      "_start": f.start(), "_name_span": (f.start(), f.end())})
        decl_spans.append((f.start(), f.end()))
    starts = sorted([f["_start"] for f in funcs] + [v.start() for v in RE_VAR.finditer(text)])
    for f in funcs:
        later = [s for s in starts if s > f["_start"]]
        f["_end"] = later[0] if later else len(text)
        f["end_line"] = line_of(text, f["_end"] - 1)
    mod["functions"] = funcs
    mod["variables"] = [{"name": v.group(3), "line": line_of(text, v.start()),
                         "private": bool(v.group(2)) or "%private" in v.group(1),
                         "external": v.group(5) == "external"} for v in RE_VAR.finditer(text)]
    mod["options"] = [{"name": o.group(1), "value": o.group(2)} for o in RE_OPTION.finditer(text)]

    def owner(pos):
        for f in funcs:
            if f["_start"] <= pos < f["_end"]:
                return f["name"].split(":")[-1]
        return "(module body)"

    refs = []
    for regex, how in ((RE_CALL, "call"), (RE_FREF, "function-ref"), (RE_QNAME_STR, "qname-string")):
        for c in regex.finditer(text):
            if how == "call" and any(s <= c.start() < e for s, e in decl_spans):
                continue
            refs.append({"prefix": c.group(1), "name": c.group(2), "how": how,
                         "line": line_of(text, c.start()), "in": owner(c.start())})
    mod["_refs"] = refs
    mod["_var_refs"] = [{"prefix": v.group(1), "name": v.group(2), "line": line_of(text, v.start()), "in": owner(v.start())}
                        for v in re.finditer(r"\$(%s):(%s)" % (NAME, NAME), text)]
    # Calls to functions this module declares without a prefix (default function namespace).
    bare = {f["name"] for f in funcs if ":" not in f["name"]}
    mod["_bare_calls"] = []
    for name in sorted(bare):
        for c in re.finditer(r"(?<![\w:$#.-])%s\s*\(" % re.escape(name), text):
            if not any(s <= c.start() < e for s, e in decl_spans):
                mod["_bare_calls"].append((owner(c.start()), name))
    markers = {}
    for mid, (_, rx) in XQY_MARKERS.items():
        hits = [line_of(text, h.start()) for h in re.finditer(rx, text)]
        if hits:
            markers[mid] = hits
    mod["markers"] = markers
    mod["_strings"] = [(a or b, line_of(text, s.start())) for s in RE_STRING.finditer(text) for a, b in [s.groups()]]
    mod["_text"] = text
    return mod


def parse_sjs(path):
    raw = read(path)
    text = strip_js_comments(raw)
    mod = {"path": path, "language": "javascript", "lines": count_lines(raw, text),
           "source_comment": None, "module_namespace": None, "module_prefix": None,
           "kind": classify(path), "prefixes": {}, "default_function_namespace": None,
           "variables": [], "options": []}
    imports, aliases = [], {}
    for r in re.finditer(r"(?:(?:const|let|var)\s+(\{[^}]*\}|[\w$]+)\s*=\s*)?require\(\s*[\"']([^\"']+)[\"']\s*\)", text):
        at = r.group(2)
        repo, lib = resolve_at(path, at)
        alias = r.group(1) if r.group(1) and not r.group(1).startswith("{") else None
        if alias:
            aliases[alias] = at
        imports.append({"prefix": alias, "namespace": None, "at": at, "resolved": repo,
                        "marklogic_library": lib if lib and lib.startswith("/MarkLogic/") else None,
                        "unresolved": not repo and not (lib or "").startswith("/MarkLogic/"),
                        "line": line_of(text, r.start())})
    mod["imports"] = imports
    exported = set(re.findall(r"\bexports\.([\w$]+)\s*=", text))
    me = re.search(r"module\.exports\s*=\s*\{(.*?)\}", text, flags=re.S)
    exported_locals = set()
    if me:
        for k, v in re.findall(r"([\w$]+)\s*:\s*([\w$]+)", me.group(1)):
            exported.add(k)
            exported_locals.add(v)
    exported_locals |= set(re.findall(r"\bexports\.[\w$]+\s*=\s*([\w$]+)", text))
    funcs = []
    for f in re.finditer(r"\bfunction\s+([\w$]+)\s*\(([^)]*)\)", text):
        params = [p for p in f.group(2).split(",") if p.strip()]
        funcs.append({"name": f.group(1), "arity": len(params), "line": line_of(text, f.start()),
                      "private": f.group(1) not in exported_locals, "annotations": [],
                      "end_line": None, "_start": f.start(), "_end": len(text)})
    mod["functions"] = funcs
    mod["exports"] = sorted(exported)
    refs = []
    for c in re.finditer(r"(?<![\w$.])(%s)\.([A-Za-z_]\w*)\s*\(" % "|".join(SJS_GLOBALS), text):
        refs.append({"prefix": c.group(1), "name": c.group(2), "how": "call",
                     "line": line_of(text, c.start()), "in": "(module body)", "sjs_global": True})
    for alias, at in aliases.items():
        for c in re.finditer(r"(?<![\w$.])%s\.([A-Za-z_]\w*)\s*\(" % re.escape(alias), text):
            refs.append({"prefix": alias, "name": c.group(1), "how": "call", "line": line_of(text, c.start()),
                         "in": "(module body)", "sjs_alias_at": at})
    mod["_refs"] = refs
    markers = {}
    for mid, (_, rx) in SJS_MARKERS.items():
        hits = [line_of(text, h.start()) for h in re.finditer(rx, text)]
        if hits:
            markers[mid] = hits
    mod["markers"] = markers
    mod["_strings"] = [(a or b, line_of(text, s.start())) for s in RE_STRING.finditer(text) for a, b in [s.groups()]]
    mod["_text"] = text
    return mod


def walk(root, exts):
    found = []
    for base, dirs, files in os.walk(root):
        dirs.sort()
        for name in sorted(files):
            if name.endswith(exts):
                found.append(os.path.join(base, name).replace(os.sep, "/"))
    return sorted(found)


def module_uri(path):
    """Path as deployed in the modules database (root-relative), or None."""
    if path.startswith(MODULES_ROOT + "/"):
        return path[len(MODULES_ROOT):]
    return None


def camel_to_kebab(name):
    return re.sub(r"(?<!^)([A-Z])", lambda m: "-" + m.group(1).lower(), name)


def resolve_refs(modules):
    """Turn raw prefix:name references into in-repo edges or built-in uses."""
    by_path = {m["path"]: m for m in modules}
    for m in modules:
        declared = {}
        for f in m["functions"]:
            declared.setdefault(f["name"].split(":")[-1], f)
        m["_declared"] = declared
    for m in modules:
        callees = defaultdict(lambda: defaultdict(set))   # target path -> function -> lines
        builtins = defaultdict(list)                      # "prefix:name" -> lines (calls and name#arity refs)
        name_refs = defaultdict(list)                     # "prefix:name" -> lines (only named in a QName string)
        unresolved = defaultdict(list)
        func_edges = defaultdict(set)                     # owner function -> (target path, function)
        var_refs = defaultdict(lambda: defaultdict(set))  # target path -> variable -> lines
        for owner_name, name in m.get("_bare_calls", []):
            func_edges[owner_name].add((m["path"], name))
        for v in m.get("_var_refs", []):
            ns = m["prefixes"].get(v["prefix"])
            if ns is None or ns == m["module_namespace"]:
                continue
            for cand in [i["resolved"] for i in m["imports"] if i["prefix"] == v["prefix"] and i["resolved"]]:
                if any(x["name"].split(":")[-1] == v["name"] for x in by_path[cand]["variables"]):
                    var_refs[cand][v["name"]].add(v["line"])
                    func_edges[v["in"]].add((cand, None))
        for r in m["_refs"]:
            prefix, name = r["prefix"], r["name"]
            if m["language"] == "javascript":
                if r.get("sjs_global"):
                    key = "%s:%s" % (prefix, camel_to_kebab(name))
                    if prefix == "fn" and camel_to_kebab(name) not in FN_DATABASE_BOUND:
                        continue
                    builtins[key].append(r["line"])
                else:
                    at = r["sjs_alias_at"]
                    target = next((i["resolved"] for i in m["imports"] if i["at"] == at and i["resolved"]), None)
                    if target:
                        callees[target][name].add(r["line"])
                        func_edges[r["in"]].add((target, name))
                    elif at.startswith("/MarkLogic/"):
                        builtins["%s:%s" % (prefix, camel_to_kebab(name))].append(r["line"])
                    else:
                        unresolved["%s.%s" % (prefix, name)].append(r["line"])
                continue
            ns = m["prefixes"].get(prefix)
            candidates = [i["resolved"] for i in m["imports"] if i["prefix"] == prefix and i["resolved"]]
            if ns is not None and ns == m["module_namespace"]:
                candidates = [m["path"]] + candidates
            lib_import = any(i["prefix"] == prefix and i["marklogic_library"] for i in m["imports"])
            target = next((c for c in candidates if name in by_path[c]["_declared"]), None) if candidates else None
            if target:
                func_edges[r["in"]].add((target, name))
                if target != m["path"]:
                    callees[target][name].add(r["line"])
                continue
            if r["how"] == "qname-string" and prefix not in PREDECLARED:
                continue
            if candidates and not lib_import and ns not in PREDECLARED.values():
                unresolved["%s:%s" % (prefix, name)].append(r["line"])
                continue
            if ns in STANDARD_NS:
                if prefix == "fn" and name in FN_DATABASE_BOUND:
                    builtins["fn:%s" % name].append(r["line"])
                continue
            if ns is None:
                if r["how"] == "call":
                    unresolved["%s:%s" % (prefix, name)].append(r["line"])
                continue
            if ns.startswith("http://marklogic.com/") or lib_import:
                (name_refs if r["how"] == "qname-string" else builtins)["%s:%s" % (prefix, name)].append(r["line"])
            elif r["how"] == "call":
                unresolved["%s:%s" % (prefix, name)].append(r["line"])
        m["callees"] = {t: {fn: sorted(ls) for fn, ls in sorted(fns.items())} for t, fns in sorted(callees.items())}
        m["builtins"] = {k: sorted(v) for k, v in sorted(builtins.items())}
        m["builtin_name_refs"] = {k: sorted(v) for k, v in sorted(name_refs.items())}
        m["unresolved_calls"] = {k: sorted(v) for k, v in sorted(unresolved.items())}
        m["_func_edges"] = func_edges
        m["variable_refs"] = {t: {n: sorted(ls) for n, ls in sorted(vs.items())} for t, vs in sorted(var_refs.items())}
    # Edges that exist only as an import (no resolved call) or only as a path string.
    uris = {module_uri(m["path"]): m["path"] for m in modules if module_uri(m["path"])}
    for m in modules:
        m["imports_without_calls"] = sorted({i["resolved"] for i in m["imports"]
                                             if i["resolved"] and i["resolved"] in by_path
                                             and i["resolved"] not in m["callees"] and i["resolved"] != m["path"]
                                             and i["resolved"] not in m["variable_refs"]})
        import_ats = {i["at"] for i in m["imports"]}
        path_refs = defaultdict(list)
        for s, line in m["_strings"]:
            if s in uris and s not in import_ats and uris[s] != m["path"]:
                path_refs[uris[s]].append(line)
        m["path_string_refs"] = {k: sorted(set(v)) for k, v in sorted(path_refs.items())}
        m["dynamic_dispatch"] = sorted(
            {(k, l) for k in ("xdmp:function", "xdmp:apply", "xdmp:invoke", "xdmp:invoke-function", "xdmp:eval",
                              "xdmp:javascript-eval", "xdmp:spawn", "xdmp:spawn-function", "xdmp:value",
                              "xdmp:unpath", "fn:function-lookup")
             for l in (m["builtins"].get(k, []) if k != "fn:function-lookup"
                       else [line_of(m["_text"], h.start()) for h in re.finditer(r"\bfn:function-lookup\s*\(", m["_text"])])})
    for m in modules:
        m["depends_on"] = sorted(set(m["callees"]) | set(m["variable_refs"]) | set(m["imports_without_calls"])
                                 | set(m["path_string_refs"]))
        # An import with no static call still matters when the importer looks functions up by name
        # in that namespace at run time (fn:function-lookup with the namespace as a string literal).
        body = RE_DECL_NS.sub(" ", RE_MODULE_NS.sub(" ", RE_IMPORT.sub(" ", m["_text"]))) if m["language"] == "xquery" else ""
        literals = {x or y for x, y in RE_STRING.findall(body)}
        m["lookup_by_name_imports"] = sorted(
            t for t in m["imports_without_calls"]
            if by_path[t]["module_namespace"] in literals and "fn:function-lookup" in {k for k, _ in m["dynamic_dispatch"]})
    callers = defaultdict(set)
    for m in modules:
        for t in m["depends_on"]:
            callers[t].add(m["path"])
    for m in modules:
        m["callers"] = sorted(callers.get(m["path"], ()))


def parse_config():
    cfg = {"files": [], "range_element_indexes": [], "database_settings": [], "rest_api": [],
           "rest_properties": {}, "search_options": [], "rest_metadata": [], "trigger_definitions_in_src_main": [],
           "other_files": []}
    for path in walk(MAIN, (".json", ".xml", ".md", ".properties", ".txt")):
        raw = read(path)
        entry = {"path": path, "lines": len(raw.splitlines())}
        if "/ml-config/" in path and "/triggers/" in path:
            cfg["trigger_definitions_in_src_main"].append(path)
        if path.endswith(".json"):
            try:
                data = json.loads(re.sub(r'(?<!")%%(\w+)%%(?!")', r'"%%\1%%"', raw))
            except ValueError:
                data = None
            entry["parsed"] = data is not None
            if data is None:
                pass
            elif "/ml-config/databases/" in path:
                for idx in data.get("range-element-index", []):
                    cfg["range_element_indexes"].append(dict(idx, file=path))
                for k, v in data.items():
                    if k not in ("range-element-index",):
                        cfg["database_settings"].append({"file": path, "setting": k, "value": v})
            elif "rest-api" in data:
                for k, v in data["rest-api"].items():
                    cfg["rest_api"].append({"file": path, "setting": k, "value": v})
            elif path.endswith("rest-properties.json"):
                cfg["rest_properties"] = data
            else:
                cfg["other_files"].append(path)
        elif path.endswith(".xml") and "/services/metadata/" in path:
            root = ET.fromstring(raw)
            methods = []
            for meth in root.findall("method"):
                methods.append({"name": meth.get("name"),
                                "params": [{"name": p.get("name"), "type": p.get("type")} for p in meth.findall("param")]})
            cfg["rest_metadata"].append({"file": path, "resource": os.path.basename(path)[:-4],
                                         "title": (root.findtext("title") or "").strip(), "methods": methods})
        elif path.endswith(".xml") and "/options/" in path:
            root = ET.fromstring(raw)
            tags = sorted({re.sub(r"\{[^}]*\}", "", el.tag) for el in root.iter()})
            cfg["search_options"].append({"file": path, "name": os.path.basename(path)[:-4], "elements": tags,
                                          "collections": sorted({el.text for el in root.iter() if el.tag.endswith("}uri") and el.text})})
        else:
            cfg["other_files"].append(path)
        cfg["files"].append(entry)
    # Trigger definitions that point at a module of this repo, anywhere in the checkout.
    cfg["trigger_definitions_elsewhere"] = []
    for path in walk(EXAMPLES, (".json",)) if os.path.isdir(EXAMPLES) else []:
        if "/triggers/" in path or "trigger" in os.path.basename(path).lower():
            raw = read(path)
            m = re.search(r'"module"\s*:\s*"([^"]+)"', raw)
            if m and "smart-mastering" in m.group(1):
                ev = re.search(r'"update-kind"\s*:\s*"([^"]+)"', raw)
                when = re.search(r'"when"\s*:\s*"([^"]+)"', raw)
                cfg["trigger_definitions_elsewhere"].append(
                    {"file": path, "module": m.group(1), "update_kind": ev.group(1) if ev else None,
                     "when": when.group(1) if when else None})
    return cfg


def analyze_tests(modules):
    """Which suite touches which main module, and how."""
    by_path = {m["path"]: m for m in modules}
    uris = {module_uri(p): p for p in by_path if module_uri(p)}
    services = {os.path.splitext(os.path.basename(p))[0]: p for p in by_path if p.startswith(SERVICES + "/")}
    transforms = {os.path.splitext(os.path.basename(p))[0]: p for p in by_path if p.startswith(TRANSFORMS + "/")}
    suites = {}
    file_info = {}
    for path in walk(SUITES, ("",)):
        rel = path[len(SUITES) + 1:]
        suite = rel.split("/")[0]
        s = suites.setdefault(suite, {"name": suite, "files": 0, "test_files": [], "support_files": 0,
                                      "data_files": 0, "lines": 0})
        s["files"] += 1
        is_code = path.endswith((".xqy", ".sjs"))
        in_data = "/test-data/" in path
        raw = read(path)
        info = {"suite": suite, "imports": set(), "test_imports": set(), "rest": set(), "paths": set(),
                "calls": defaultdict(set)}
        if is_code and not in_data:
            base = os.path.basename(path)
            if "/lib/" in path or re.match(r"(suite-?)?(setup|teardown)\.|suite(Setup|Teardown)\.|db-initialize\.", base, flags=re.I):
                s["support_files"] += 1
            else:
                s["test_files"].append(path)
            s["lines"] += len(raw.splitlines())
            mod = parse_xqy(path) if path.endswith(".xqy") else parse_sjs(path)
            for i in mod["imports"]:
                if i["resolved"] in by_path:
                    info["imports"].add(i["resolved"])
                elif i["resolved"]:
                    info["test_imports"].add(i["resolved"])
            import_ats = {i["at"] for i in mod["imports"]}
            for r in mod["_refs"]:
                if mod["language"] == "javascript":
                    at = r.get("sjs_alias_at")
                    target = next((i["resolved"] for i in mod["imports"] if i["at"] == at and i["resolved"]), None)
                    fname = camel_to_kebab(r["name"])
                else:
                    cands = [i["resolved"] for i in mod["imports"] if i["prefix"] == r["prefix"] and i["resolved"]]
                    target = next((c for c in cands if c in by_path and r["name"] in by_path[c]["_declared"]), None)
                    fname = r["name"]
                if target in by_path:
                    decl = by_path[target]["_declared"]
                    if fname in decl or r["name"] in decl:
                        info["calls"][target].add(fname if fname in decl else r["name"])
            for s_, _ in mod["_strings"]:
                if s_ in uris and s_ not in import_ats:
                    info["paths"].add(uris[s_])
        else:
            s["data_files"] += 1
            for uri, p in uris.items():
                if uri in raw:
                    info["paths"].add(p)
        for name in re.findall(r"v1/resources/([\w-]+)", raw):
            if name in services:
                info["rest"].add(services[name])
        for name in re.findall(r"transform=([\w-]+)", raw):
            if name in transforms:
                info["rest"].add(transforms[name])
        file_info[path] = info
    # Follow imports of test libraries (lib/lib.xqy, cross-suite libs) to main modules.
    def closure(path, seen):
        info = file_info.get(path)
        if not info or path in seen:
            return
        seen.add(path)
        yield path
        for t in info["test_imports"]:
            for x in closure(t, seen):
                yield x
    coverage = defaultdict(lambda: defaultdict(lambda: {"import": set(), "rest": set(), "path": set()}))
    called = defaultdict(lambda: defaultdict(set))
    for path, info in file_info.items():
        suite = info["suite"]
        for reached in closure(path, set()):
            ri = file_info[reached]
            for mpath in ri["imports"]:
                coverage[mpath][suite]["import"].add(path)
            for mpath in ri["rest"]:
                coverage[mpath][suite]["rest"].add(path)
            for mpath in ri["paths"]:
                coverage[mpath][suite]["path"].add(path)
            for mpath, fns in ri["calls"].items():
                for fn in fns:
                    called[mpath][fn].add(suite)
    for s in suites.values():
        s["test_files"] = sorted(s["test_files"])
    return suites, coverage, called


def reachable(start, graph):
    seen, stack = set(), list(start)
    while stack:
        n = stack.pop()
        if n in seen:
            continue
        seen.add(n)
        stack.extend(graph.get(n, ()))
    return seen


def strongly_connected(graph):
    """Tarjan; returns components with more than one node (import cycles)."""
    index, low, on, stack, out, counter = {}, {}, set(), [], [], [0]

    def visit(v):
        index[v] = low[v] = counter[0]
        counter[0] += 1
        stack.append(v)
        on.add(v)
        for w in graph.get(v, ()):
            if w not in index:
                visit(w)
                low[v] = min(low[v], low[w])
            elif w in on:
                low[v] = min(low[v], index[w])
        if low[v] == index[v]:
            comp = []
            while True:
                w = stack.pop()
                on.discard(w)
                comp.append(w)
                if w == v:
                    break
            if len(comp) > 1:
                out.append(sorted(comp))
    for v in sorted(graph):
        if v not in index:
            visit(v)
    return sorted(out)


def analyze():
    paths = walk(MAIN, (".xqy", ".sjs"))
    modules = [parse_xqy(p) if p.endswith(".xqy") else parse_sjs(p) for p in paths]
    resolve_refs(modules)
    config = parse_config()
    suites, coverage, called = analyze_tests(modules)
    graph = {m["path"]: m["depends_on"] for m in modules}
    direct = {p for p, per in coverage.items() if any(k["import"] or k["rest"] for k in per.values())}
    by_path_ref = {p for p, per in coverage.items() if any(k["path"] for k in per.values())} - direct
    transitive = reachable(direct | by_path_ref, graph) - direct - by_path_ref
    meta = {r["resource"]: r for r in config["rest_metadata"]}
    for m in modules:
        p = m["path"]
        per = coverage.get(p, {})
        m["test_coverage"] = {
            "level": "direct" if p in direct else "path-reference" if p in by_path_ref
                     else "transitive-only" if p in transitive else "none",
            "suites": {s: {k: sorted(v) for k, v in kinds.items() if v} for s, kinds in sorted(per.items())},
        }
        public = [f for f in m["functions"] if not f["private"]]
        names = sorted({f["name"].split(":")[-1] for f in public})
        m["public_functions_called_by_tests"] = {n: sorted(called[p][n]) for n in names if called[p].get(n)}
        m["public_function_names"] = names
        if m["kind"] in ("rest-resource", "rest-transform"):
            m["rest_name"] = os.path.splitext(os.path.basename(p))[0]
            m["rest_metadata"] = meta.get(m["rest_name"])
            if m["language"] == "xquery":
                m["rest_methods"] = sorted({f["name"].split(":")[-1].upper() for f in m["functions"]
                                            if f["name"].split(":")[-1] in ("get", "post", "put", "delete", "transform")})
            else:
                m["rest_methods"] = sorted(e.upper() for e in m.get("exports", []))
    return {"modules": modules, "config": config, "suites": suites, "graph": graph,
            "cycles": strongly_connected(graph)}
