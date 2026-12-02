#!/usr/bin/env python3
"""Derive the as-is (implicit) data model of this MarkLogic application from the repo.

Reads only files in the repo; writes only under docs/schema/as-is/.
Standard library only (Python 3.9+).  Run from anywhere:

    python3 docs/schema/scripts/scan_as_is.py

Sources of truth, in order:
  1. src/main/ml-config/**            -> database settings and indexes (every key)
  2. src/main/ml-modules/**/*.xqy|sjs -> constants, URI directories, read/write calls,
                                         call graph, sem:triple constructions, SPARQL IRIs
  3. sample data (src/test/.../test-data, examples/*)
                                      -> observed fields, types and cardinality
  4. model_claims.json                -> hand-written claims for what has no sample file;
                                         each claim's evidence substring is re-located on
                                         every run and the script fails if it is gone
"""
import csv, hashlib, json, os, re, sys
import xml.etree.ElementTree as ET
from collections import defaultdict, OrderedDict

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
OUT = os.path.join(REPO, "docs", "schema", "as-is")
MOD_ROOT = "src/main/ml-modules"
VENDORED = "root/mlpm_modules/"          # third-party library, not application code
ENTRY_PREFIXES = ("services/", "transforms/")
ENTRY_FILES = ("root/com.marklogic.smart-mastering/match-and-merge-trigger.xqy",)

NS = OrderedDict([
    ("http://marklogic.com/entity-services", "es"),
    ("http://marklogic.com/smart-mastering", "sm"),
    ("http://marklogic.com/smart-mastering/matcher", "matcher"),
    ("http://marklogic.com/smart-mastering/merging", "merging"),
    ("http://marklogic.com/semantics", "sem"),
    ("http://marklogic.com/cts", "cts"),
    ("http://marklogic.com/xdmp/thesaurus", "thsr"),
    ("http://www.w3.org/XML/1998/namespace", "xml"),
])

WRITE_OPS = ["xdmp:document-insert", "xdmp:document-delete", "xdmp:document-set-collections",
             "xdmp:document-add-collections", "xdmp:document-remove-collections",
             "xdmp:node-replace", "xdmp:node-delete", "xdmp:node-insert-child",
             "sem:rdf-insert", "sem:graph-insert", "xdmp.documentInsert"]
READ_OPS = ["fn:doc", "fn:doc-available", "fn:collection", "cts:search", "cts:uris", "cts:values",
            "cts:triples", "sem:sparql", "sem:database-nodes", "xdmp:estimate", "xdmp:exists",
            "xdmp:document-get-collections", "xdmp:document-get-permissions",
            "xdmp:node-collections", "xdmp:node-permissions", "thsr:lookup", "spell:suggest",
            "cts.uris", "fn.doc", "xdmp.documentGetCollections", "es:instance-from-document",
            "es.instanceFromDocument"]
LOCK_OPS = ["xdmp:lock-for-update"]
DYNAMIC = ["fun-ext:function-lookup", "fn:function-lookup", "xdmp:apply", "xdmp:invoke", "xdmp:eval",
           "xdmp:spawn-function", "xdmp:invoke-function"]


def rel(p):
    return os.path.relpath(p, REPO).replace(os.sep, "/")


def read(p):
    with open(os.path.join(REPO, p), encoding="utf-8", errors="replace") as f:
        return f.read()


def walk(base, exts):
    out = []
    for d, _, fs in os.walk(os.path.join(REPO, base)):
        for f in fs:
            if f.lower().endswith(exts):
                out.append(rel(os.path.join(d, f)))
    return sorted(out)


def line_of(text, idx):
    return text.count("\n", 0, idx) + 1


def strip_comments(text, sjs):
    """Blank out comments, keeping offsets and newlines intact."""
    pat = r"/\*.*?\*/|//[^\n]*" if sjs else r"\(:.*?:\)"
    return re.sub(pat, lambda m: re.sub(r"[^\n]", " ", m.group(0)), text, flags=re.S)


def balanced(text, start, limit=4000):
    """text[start] is '('; return index after the matching ')'."""
    depth, i, q = 0, start, None
    end = min(len(text), start + limit)
    while i < end:
        c = text[i]
        if q:
            if c == q:
                q = None
        elif c in "\"'":
            q = c
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return end


def split_args(s):
    out, depth, q, cur = [], 0, None, ""
    for c in s:
        if q:
            cur += c
            if c == q:
                q = None
            continue
        if c in "\"'":
            q = c
        elif c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "," and depth == 0:
            out.append(cur.strip()); cur = ""
            continue
        cur += c
    if cur.strip():
        out.append(cur.strip())
    return out


# --------------------------------------------------------------------------- config
def flatten(v, prefix=""):
    if isinstance(v, dict):
        for k, x in v.items():
            yield from flatten(x, prefix + "/" + k if prefix else k)
    elif isinstance(v, list):
        if not v:
            yield prefix + "[]", "(empty list)"
        for i, x in enumerate(v):
            yield from flatten(x, "%s[%d]" % (prefix, i))
    else:
        yield prefix, v


def load_json_tokens(p):
    """ml-gradle config files contain %%TOKENS%%, sometimes unquoted."""
    t = read(p)
    t = re.sub(r'(:\s*)(%%\w+%%)', r'\1"\2"', t)
    return json.loads(t)


def scan_config():
    main = []
    for p in walk("src/main/ml-config", (".json",)):
        main.append({"file": p, "settings": [{"key": k, "value": v} for k, v in flatten(load_json_tokens(p))]})
    main.append({"file": MOD_ROOT + "/rest-properties.json",
                 "settings": [{"key": k, "value": v} for k, v in flatten(json.loads(read(MOD_ROOT + "/rest-properties.json")))]})
    indexes = []
    for p in walk("src/main/ml-config", (".json",)):
        for k, v in load_json_tokens(p).items():
            if isinstance(v, list) and ("index" in k or "lexicon" in k or k == "field"):
                for ix in v:
                    indexes.append(dict({"file": p, "kind": k}, **ix))
    examples = []
    for p in walk("examples", (".json",)):
        if "/databases/" not in p:
            continue
        try:
            d = load_json_tokens(p)
        except ValueError:
            continue
        keep = {k: v for k, v in d.items() if "index" in k or "lexicon" in k or k in ("field", "triple-index", "schema-database", "triggers-database", "database-name")}
        examples.append({"file": p, "settings": keep})
    search_opts = []
    for p in walk(MOD_ROOT + "/options", (".xml",)):
        root = ET.parse(os.path.join(REPO, p)).getroot()
        search_opts.append({"file": p, "collections_required": [e.text for e in root.iter("{http://marklogic.com/cts}uri")],
                            "search_option": [e.text for e in root.iter("{http://marklogic.com/appservices/search}search-option")]})
    return {"main": main, "indexes": indexes, "examples": examples, "search_options": search_opts}


# --------------------------------------------------------------------------- modules
class Module:
    def __init__(self, path):
        self.path = path                          # repo relative
        self.key = path[len(MOD_ROOT) + 1:]       # relative to module root
        self.sjs = path.endswith(".sjs")
        self.raw = read(path)
        self.text = strip_comments(self.raw, self.sjs)
        self.prefix_ns, self.own_ns, self.imports = {}, None, {}
        self.vars, self.funcs = {}, []
        if not self.sjs:
            self._parse_xq()
        else:
            for m in re.finditer(r"\bfunction\s+([A-Za-z_]\w*)\s*\(", self.text):
                self.funcs.append({"name": m.group(1), "local": m.group(1), "start": m.start()})
        if not self.funcs or self.text[:self.funcs[0]["start"]].strip():
            self.funcs.insert(0, {"name": "(module body)", "local": "(module body)", "start": 0})
        for i, f in enumerate(self.funcs):
            f["end"] = self.funcs[i + 1]["start"] if i + 1 < len(self.funcs) else len(self.text)
            f["body"] = self.text[f["start"]:f["end"]]
            f["line"] = line_of(self.text, f["start"])
            f["module"] = self.key

    def _parse_xq(self):
        t = self.text
        m = re.search(r'module\s+namespace\s+([\w.-]+)\s*=\s*"([^"]+)"', t)
        if m and not t[:m.start()].rstrip().endswith("import"):
            self.own_ns = m.group(2); self.prefix_ns[m.group(1)] = m.group(2)
        for m in re.finditer(r'declare\s+namespace\s+([\w.-]+)\s*=\s*"([^"]*)"', t):
            self.prefix_ns[m.group(1)] = m.group(2)
        for m in re.finditer(r'import\s+module\s+namespace\s+([\w.-]+)\s*=\s*"([^"]+)"\s*at\s*((?:"[^"]+"\s*,?\s*)+);', t):
            self.prefix_ns[m.group(1)] = m.group(2)
            for at in re.findall(r'"([^"]+)"', m.group(3)):
                if at.startswith("/MarkLogic/"):
                    continue
                tgt = "root" + at if at.startswith("/") else os.path.normpath(os.path.join(os.path.dirname(self.key), at)).replace(os.sep, "/")
                self.imports.setdefault(m.group(2), []).append(tgt)
        for m in re.finditer(r'declare\s+(?:private\s+)?variable\s+\$([\w:.-]+)(?:\s+as\s+[\w:.?+*()-]+)?\s*:=\s*(.*?);\s*$', t, flags=re.S | re.M):
            self.vars[m.group(1).split(":")[-1]] = (m.group(2).strip(), line_of(t, m.start()))
        for m in re.finditer(r'declare\s+(?:%[\w:.-]+(?:\([^)]*\))?\s+)*(?:private\s+)?function\s+([\w:.-]+)\s*\(', t):
            self.funcs.append({"name": m.group(1), "local": m.group(1).split(":")[-1], "start": m.start()})


def load_modules():
    mods = []
    for p in walk(MOD_ROOT, (".xqy", ".sjs")):
        if p[len(MOD_ROOT) + 1:].startswith(VENDORED):
            continue
        mods.append(Module(p))
    return mods


def eval_expr(expr, mod, consts, depth=0):
    """Evaluate simple XQuery string expressions: literals, $vars, ||, sem:iri(), QName namespace lookups."""
    expr = expr.strip()
    if depth > 6:
        return None
    m = re.fullmatch(r'sem:iri\((.*)\)', expr, flags=re.S)
    if m:
        return eval_expr(m.group(1), mod, consts, depth + 1)
    m = re.fullmatch(r'fn:namespace-uri-from-QName\(xs:QName\("([\w.-]+):[\w.-]+"\)\)', expr)
    if m:
        return mod.prefix_ns.get(m.group(1))
    parts = split_concat(expr)
    if len(parts) > 1:
        vals = [eval_expr(p, mod, consts, depth + 1) for p in parts]
        return None if any(v is None for v in vals) else "".join(vals)
    m = re.fullmatch(r'"([^"]*)"|\'([^\']*)\'', expr)
    if m:
        return m.group(1) if m.group(1) is not None else m.group(2)
    m = re.fullmatch(r'\$([\w:.-]+)', expr)
    if m:
        name = m.group(1)
        local = name.split(":")[-1]
        if name.startswith("const:") and local in consts:
            return consts[local]["value"]
        if local in mod.vars:
            return eval_expr(mod.vars[local][0], mod, consts, depth + 1)
    return None


def split_concat(expr):
    out, depth, q, cur, i = [], 0, None, "", 0
    while i < len(expr):
        c = expr[i]
        if q:
            cur += c
            if c == q:
                q = None
        elif c in "\"'":
            q = c; cur += c
        elif c in "([{":
            depth += 1; cur += c
        elif c in ")]}":
            depth -= 1; cur += c
        elif c == "|" and expr[i:i + 2] == "||" and depth == 0:
            out.append(cur); cur = ""; i += 1
        else:
            cur += c
        i += 1
    out.append(cur)
    return [p.strip() for p in out]


def scan_constants(mods):
    consts, dirs = OrderedDict(), []
    cmod = next(m for m in mods if m.key.endswith("/constants.xqy"))
    for name, (expr, line) in cmod.vars.items():
        v = eval_expr(expr, cmod, {})
        if v is None:
            m = re.search(r'"([^"]+)"', expr)
            v = m.group(1) if m else expr
        consts[name] = {"name": name, "value": v, "line": line, "file": cmod.path, "uses": []}
    for m in mods:
        for name in consts:
            for mm in re.finditer(r'\$(?:const(?:ants)?:)' + re.escape(name) + r'(?![\w-])', m.text):
                consts[name]["uses"].append("%s:%d" % (m.key, line_of(m.text, mm.start())))
        for name, (expr, line) in m.vars.items():
            mm = re.fullmatch(r'"(/[^"]*/)"', expr)
            if mm:
                dirs.append({"variable": name, "value": mm.group(1), "file": m.path, "line": line})
        for mm in re.finditer(r'["\'](/(?:com\.marklogic\.smart-mastering|mdm)/[\w./-]*/)["\']', m.text):
            if not any(d["value"] == mm.group(1) and d["file"] == m.path for d in dirs):
                dirs.append({"variable": "(literal)", "value": mm.group(1), "file": m.path, "line": line_of(m.text, mm.start())})
    # collection-name literals used without the constant
    literal_colls = []
    for m in mods:
        for mm in re.finditer(r'["\'](mdm-[\w:/*-]+)["\']', m.text):
            if m.key.endswith("/constants.xqy"):
                continue
            literal_colls.append({"value": mm.group(1), "at": "%s:%d" % (m.key, line_of(m.text, mm.start()))})
    return consts, dirs, literal_colls


def op_hits(body, ops):
    for op in ops:
        for m in re.finditer(r'(?<![\w:.-])' + re.escape(op) + r'(?=\s*\(|"|#)', body):
            yield op, m.start()


def scan_access(mods, claims):
    """Attribute each database read/write call to document types.

    basis 'args'     : a marker of the type appears inside the call's own argument text
    basis 'function' : no marker in the arguments; the enclosing function mentions the type
    """
    types = claims["doc_types"]
    funcs = {}                                   # (module key, local) -> func
    by_ns = defaultdict(list)
    for m in mods:
        for f in m.funcs:
            funcs[(m.key, f["local"])] = f
            if m.own_ns:
                by_ns[(m.own_ns, f["local"])].append((m.key, f["local"]))
    access, unattributed, dynamic = [], [], []
    labels = claims.get("call_labels", [])
    for m in mods:
        raw_lines = m.raw.split("\n")
        for f in m.funcs:
            body = f["body"]
            fmarks = {t["id"] for t in types if any(k in body for k in t["markers"])}
            f["direct"] = defaultdict(set)
            for kind, ops in (("W", WRITE_OPS), ("R", READ_OPS), ("L", LOCK_OPS)):
                for op, pos in op_hits(body, ops):
                    p = body.find("(", pos)
                    span = body[pos:balanced(body, p)] if p != -1 and p - pos < len(op) + 40 else body[pos:pos + 200]
                    amarks = {t["id"] for t in types if any(k in span for k in t["markers"])}
                    line = line_of(m.text, f["start"] + pos)
                    src_line = raw_lines[line - 1]
                    lab = [l for l in labels if l["module"] == m.key and l["line_contains"] in src_line]
                    note = ""
                    if lab:
                        basis, hit, note = "label", set(lab[0]["types"]), lab[0]["why"]
                        lab[0]["_used"] = lab[0].get("_used", 0) + 1
                    elif amarks:
                        basis, hit = "args", amarks
                    elif len(fmarks) == 1:
                        basis, hit = "function", fmarks
                    else:
                        basis, hit = "none", set()
                    if not hit:
                        unattributed.append({"module": m.key, "function": f["name"], "op": op, "line": line, "kind": kind,
                                             "reason": note or ("enclosing function mentions %d document types" % len(fmarks))})
                    for tid in sorted(hit):
                        access.append({"type": tid, "module": m.key, "function": f["name"], "op": op,
                                       "kind": kind, "line": line, "basis": basis, "note": note})
                        f["direct"][tid].add(kind)
            for op, pos in op_hits(body, DYNAMIC):
                dynamic.append({"module": m.key, "function": f["name"], "op": op, "line": line_of(m.text, f["start"] + pos)})
            # calls
            f["calls"] = set()
            if not m.sjs:
                for mm in re.finditer(r'(?<![\w$:.-])([A-Za-z][\w.-]*):([A-Za-z_][\w.-]*)\s*[(#]', body):
                    ns = m.prefix_ns.get(mm.group(1))
                    for tgt in by_ns.get((ns, mm.group(2)), []):
                        f["calls"].add(tgt)
                own = {x["local"] for x in m.funcs}
                for mm in re.finditer(r'(?<![\w$:.-])([A-Za-z_][\w.-]*)\s*\(', body):
                    if mm.group(1) in own and mm.start() > 20:
                        f["calls"].add((m.key, mm.group(1)))
                f["calls"].discard((m.key, f["local"]))
                if f["local"] != "(module body)" and (m.key, "(module body)") in funcs:
                    f["calls"].add((m.key, "(module body)"))     # global variable initialisers
    stale = [l for l in labels if not l.get("_used")]
    if stale:
        sys.exit("CALL LABEL MATCHES NOTHING (model_claims.json is stale): %r" % stale[0])
    # transitive closure per function
    def closure(key, seen):
        if key in seen:
            return {}
        seen.add(key)
        f = funcs[key]
        res = {t: set(k) for t, k in f["direct"].items()}
        for c in f["calls"]:
            for t, ks in closure(c, seen).items():
                res.setdefault(t, set()).update(ks)
        return res
    entry = []
    for m in mods:
        if m.key.startswith(ENTRY_PREFIXES) or m.key in ENTRY_FILES:
            agg = {}
            for f in m.funcs:
                for t, ks in closure((m.key, f["local"]), set()).items():
                    agg.setdefault(t, set()).update(ks)
            entry.append({"module": m.key, "reaches": {t: "".join(sorted(ks)) for t, ks in sorted(agg.items())}})
    callers = defaultdict(set)
    for key, f in funcs.items():
        for c in f["calls"]:
            callers[c].add(key)
    return access, unattributed, dynamic, entry, funcs, callers


def scan_triples(mods, consts, funcs, callers):
    written, sparql = [], []
    allcode = {p: read(p) for p in walk("src", (".xqy", ".sjs")) + walk("examples", (".xqy", ".sjs"))}
    for m in mods:
        if m.sjs:
            continue
        for f in m.funcs:
            for mm in re.finditer(r'(?<![\w:.-])sem:triple\s*\(', f["body"]):
                a = f["start"] + mm.end() - 1
                args = split_args(m.text[a + 1:balanced(m.text, a) - 1])
                if len(args) != 3:
                    continue
                pred = eval_expr(args[1], m, consts)
                obj = eval_expr(args[2], m, consts)
                written.append({"module": m.key, "function": f["name"], "line": line_of(m.text, a),
                                "subject": " ".join(args[0].split()), "predicate": pred or "(dynamic) " + " ".join(args[1].split()),
                                "object": obj if (obj and pred and pred.endswith("#type")) else " ".join(args[2].split()),
                                "_key": (m.key, f["local"])})
            for mm in re.finditer(r'(?<![\w:.-])sem:sparql\s*\(', f["body"]):
                a = f["start"] + mm.end() - 1
                q = m.text[a:balanced(m.text, a, 6000)]
                sparql.append({"module": m.key, "function": f["name"], "line": line_of(m.text, a),
                               "iris": sorted(set(re.findall(r'<(https?://[^>\s]+)>', q))),
                               "variables_bound": sorted(set(re.findall(r'\$const:[\w-]+', q)))})
    # how is each constructing function persisted / reached?
    def roots(key, seen):
        if key in seen:
            return set()
        seen.add(key)
        cs = callers.get(key, set())
        if not cs:
            return {key}
        out = set()
        for c in cs:
            out |= roots(c, seen)
        return out
    def chain_has(key, ops, seen):
        if key in seen:
            return None
        seen.add(key)
        for op, _ in op_hits(funcs[key]["body"], ops):
            return "%s in %s" % (op, funcs[key]["name"])
        for c in callers.get(key, set()):
            r = chain_has(c, ops, seen)
            if r:
                return r
        return None
    for w in written:
        key = w.pop("_key")
        rs = sorted(roots(key, set()))
        ext = 0
        for rk in rs:
            name = funcs[rk]["local"]
            defining = MOD_ROOT + "/" + rk[0]
            for p, t in allcode.items():
                if p != defining:
                    ext += len(re.findall(r'(?<![\w-])' + re.escape(name) + r'(?![\w-])', t))
        w["persisted_by"] = chain_has(key, ["sem:rdf-insert", "sem:graph-insert"], set()) or "not inserted as managed triples (returned to caller)"
        w["top_callers"] = ["%s#%s" % (rk[0].split("/")[-1], funcs[rk]["local"]) for rk in rs]
        w["references_outside_defining_module"] = ext
    graphs = []
    for m in mods:
        for mm in re.finditer(r'sem:graph-insert\s*\(\s*sem:iri\("([^"]+)"\)', m.text):
            graphs.append({"graph": mm.group(1), "at": "%s:%d" % (m.key, line_of(m.text, mm.start()))})
    return written, sparql, graphs


# --------------------------------------------------------------------------- samples
def qn(tag):
    if tag.startswith("{"):
        ns, local = tag[1:].split("}")
        if ns not in NS:
            NS[ns] = "ns%d" % (len(NS) + 1)
        return NS[ns] + ":" + local
    return tag


def vtype(v):
    if v is None or v.strip() == "":
        return "empty"
    v = v.strip()
    if v in ("true", "false"):
        return "boolean"
    if re.fullmatch(r"-?\d+", v):
        return "integer"
    if re.fullmatch(r"-?\d*\.\d+", v):
        return "decimal"
    if re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?(Z|[+-]\d\d:\d\d)?", v):
        return "dateTime"
    if re.fullmatch(r"\d{4}-\d\d-\d\d", v):
        return "date"
    return "string"


class Shape:
    def __init__(self):
        self.paths = OrderedDict()   # path -> dict(types, docs, min, max, parent_instances)
        self.docs = 0

    def _p(self, path):
        return self.paths.setdefault(path, {"types": set(), "docs": set(), "min": None, "max": 0, "n": 0})

    def count(self, path, n, doc):
        p = self._p(path)
        p["min"] = n if p["min"] is None else min(p["min"], n)
        p["max"] = max(p["max"], n)
        if n:
            p["docs"].add(doc); p["n"] += n

    def typ(self, path, t):
        self._p(path)["types"].add(t)

    def add_xml(self, el, path, doc):
        for k, v in el.attrib.items():
            ap = path + "/@" + qn(k)
            self.count(ap, 1, doc); self.typ(ap, vtype(v))
        kids = list(el)
        if not kids:
            self.typ(path, vtype(el.text))
        else:
            self.typ(path, "element")
            if el.text and el.text.strip():
                self.typ(path, "mixed")
        names = OrderedDict()
        for k in kids:
            names.setdefault(qn(k.tag), []).append(k)
        for name, ks in names.items():
            self.count(path + "/" + name, len(ks), doc)
            for k in ks:
                self.add_xml(k, path + "/" + name, doc)
        self._seen_children(path, set(names) | {"@" + qn(k) for k in el.attrib}, doc)

    def add_json(self, v, path, doc):
        if isinstance(v, dict):
            self.typ(path, "object")
            for k, x in v.items():
                cp = path + "/" + k
                if isinstance(x, list):
                    self.count(cp, len(x), doc)
                    if not x:
                        self.typ(cp, "array(empty)")
                    for i in x:
                        self.add_json(i, cp, doc)
                    self._p(cp)["array"] = True
                else:
                    self.count(cp, 1, doc)
                    self.add_json(x, cp, doc)
            self._seen_children(path, set(v), doc)
        elif isinstance(v, bool):
            self.typ(path, "boolean")
        elif isinstance(v, int):
            self.typ(path, "number(integer)")
        elif isinstance(v, float):
            self.typ(path, "number(decimal)")
        elif v is None:
            self.typ(path, "null")
        else:
            t = vtype(v)
            self.typ(path, "string" if t in ("string", "empty") else "string(%s)" % t)

    def _seen_children(self, path, present, doc):
        p = self._p(path)
        p.setdefault("child_sets", []).append(present)

    def rows(self):
        # a child missing from some instance of its parent has min 0
        for path, p in self.paths.items():
            for cs in p.get("child_sets", []):
                for cpath, c in self.paths.items():
                    if cpath.startswith(path + "/") and "/" not in cpath[len(path) + 1:]:
                        name = cpath[len(path) + 1:]
                        if name not in cs:
                            c["min"] = 0
        out = []
        for path, p in self.paths.items():
            mx = "n" if p.get("array") or p["max"] > 1 else str(p["max"])
            mn = p["min"] if p["min"] is not None else 1
            if p.get("array"):
                mn = min(mn, p["min"] if p["min"] is not None else 0)
            out.append({"path": path, "types": "|".join(sorted(p["types"])) or "element",
                        "cardinality": "%s..%s" % (mn, mx) if str(mn) != mx else mx,
                        "max_observed": p["max"], "docs": len(p["docs"]), "occurrences": p["n"]})
        return out


def classify_xml(root):
    return {"es:envelope": "content", "matcher:options": "match_options", "merging:options": "merge_options",
            "thsr:thesaurus": "thesaurus"}.get(qn(root.tag), "raw_record")


def classify_json(d, path):
    if not isinstance(d, dict):
        return "raw_record"
    if "envelope" in d:
        return "content"
    if "info" in d and "definitions" in d:
        return "entity_model"
    if "options" in d and isinstance(d["options"], dict):
        o = d["options"]
        if any(k in o for k in ("scoring", "thresholds")):
            return "match_options"
        if any(k in o for k in ("merging", "matchOptions", "mergeStrategies", "tripleMerge")):
            return "merge_options"
    return "raw_record"


def suite_uri_map(suite_dir):
    """Resolve lib/*.xqy  map:entry($URI, "file")  pairs to (declared uri, file name)."""
    pairs, lits = [], {}
    for p in walk(suite_dir, (".xqy",)):
        if "/lib/" not in p:
            continue
        t = strip_comments(read(p), False)
        for m in re.finditer(r'declare\s+variable\s+\$([\w:.-]+)(?:\s+as\s+[\w:?*+]+)?\s*:=\s*"([^"]*)"\s*;', t):
            lits[m.group(1).split(":")[-1]] = m.group(2)
        for m in re.finditer(r'map:entry\(\s*(\$[\w:.-]+|"[^"]*")\s*,\s*(\$[\w:.-]+|"[^"]*")\s*\)', t):
            a, b = [x.strip('"') if x.startswith('"') else lits.get(x[1:].split(":")[-1]) for x in m.groups()]
            if a and b and a.startswith("/") and re.search(r"\.(xml|json)$", b):
                pairs.append((a, b, "%s:%d" % (p, line_of(t, m.start()))))
    return pairs


def scan_samples():
    files = [p for p in walk("src/test/ml-modules/root/test/suites", (".xml", ".json", ".csv")) if "/test-data/" in p]
    for ex in sorted(os.listdir(os.path.join(REPO, "examples"))):
        base = "examples/" + ex
        for sub in ("data", "smart-mastering-config"):
            if os.path.isdir(os.path.join(REPO, base, sub)):
                files += walk(base + "/" + sub, (".xml", ".json", ".csv"))
        if os.path.isdir(os.path.join(REPO, base, "plugins/entities")):
            files += [p for p in walk(base + "/plugins/entities", (".json",)) if p.endswith(".entity.json")]
    shapes, inventory, embedded, problems = defaultdict(Shape), [], defaultdict(lambda: defaultdict(int)), []
    uri_maps = {}
    for p in files:
        ext = p.rsplit(".", 1)[1].lower()
        group = p.split("/test/suites/")[1].split("/")[0] if "/test/suites/" in p else "/".join(p.split("/")[:2])
        text = read(p)
        entry = {"file": p, "group": group, "format": ext, "bytes": len(text.encode("utf-8")),
                 "sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}
        try:
            if ext == "xml":
                root = ET.fromstring(text.encode("utf-8"))
                entry["doc_type"] = classify_xml(root)
                entry["root"] = qn(root.tag)
                sh = shapes[(entry["doc_type"], "xml")]
                sh.docs += 1; sh.count(qn(root.tag), 1, p); sh.add_xml(root, qn(root.tag), p)
                for t in root.iter("{http://marklogic.com/semantics}triple"):
                    pr = t.find("{http://marklogic.com/semantics}predicate")
                    if pr is not None and pr.text:
                        embedded[pr.text.strip()][entry["doc_type"] + "/xml"] += 1
            elif ext == "json":
                d = json.loads(text)
                entry["doc_type"] = classify_json(d, p)
                entry["root"] = next(iter(d)) if isinstance(d, dict) and d else ""
                sh = shapes[(entry["doc_type"], "json")]
                sh.docs += 1; sh.count("$", 1, p); sh.add_json(d, "$", p)
                def trip(v):
                    if isinstance(v, dict):
                        if "predicate" in v and "subject" in v:
                            embedded[str(v["predicate"])][entry["doc_type"] + "/json"] += 1
                        for x in v.values():
                            trip(x)
                    elif isinstance(v, list):
                        for x in v:
                            trip(x)
                trip(d)
            else:
                rows = list(csv.reader(text.splitlines()))
                entry["doc_type"] = "raw_record"; entry["root"] = "csv"
                entry["csv_columns"] = rows[0]; entry["csv_rows"] = len(rows) - 1
        except (ET.ParseError, ValueError) as e:
            entry["doc_type"] = "unparseable"; entry["error"] = str(e)[:120]
            problems.append(entry)
        inventory.append(entry)
        if "/test/suites/" in p:
            sd = p.split("/test-data/")[0]
            if sd not in uri_maps:
                uri_maps[sd] = suite_uri_map(sd)
    # URIs: one inventory "load unit" per (declared uri, file) pair, else a synthetic path URI
    units = []
    for e in inventory:
        if e["doc_type"] == "unparseable" or e["format"] == "csv":
            continue
        declared = []
        if "/test/suites/" in e["file"]:
            sd = e["file"].split("/test-data/")[0]
            declared = [(u, src) for (u, f, src) in uri_maps[sd] if f == os.path.basename(e["file"])]
        seen = set()
        for u, src in declared:
            if u in seen:
                continue
            seen.add(u)
            units.append({"uri": "/test/suites/%s%s" % (e["group"], u), "declared_uri": u, "uri_source": "suite lib (" + src + ")",
                          "file": e["file"], "doc_type": e["doc_type"], "format": e["format"], "group": e["group"]})
        if not declared:
            units.append({"uri": "/repo/" + e["file"], "declared_uri": None, "uri_source": "synthetic (repo path; no URI found in a suite lib)",
                          "file": e["file"], "doc_type": e["doc_type"], "format": e["format"], "group": e["group"]})
    last, shadowed = {}, []
    for u in units:
        if u["uri"] in last:
            shadowed.append(dict(last[u["uri"]], shadowed_by=u["file"]))
        last[u["uri"]] = u
    units = list(last.values())
    return shapes, inventory, units, shadowed, embedded, problems


# --------------------------------------------------------------------------- claims
def resolve_claims(claims):
    cache = {}
    def loc(ev):
        f, sub = ev
        path = claims["module_root"] + "/" + f
        if path not in cache:
            cache[path] = read(path)
        i = cache[path].find(sub)
        if i == -1:
            sys.exit("EVIDENCE NOT FOUND (model_claims.json is stale): %s :: %r" % (path, sub[:80]))
        return "%s:%d" % (path, line_of(cache[path], i))
    n = 0
    for t in claims["doc_types"]:
        for k in ("collections", "uri", "permissions"):
            t[k] = [{"claim": c, "evidence": loc(ev)} for c, ev in t[k]]; n += len(t[k])
        for f in t.get("fields", []):
            f["evidence"] = loc(f["evidence"]); n += 1
    for r in claims["relationships"]:
        r["evidence"] = loc(r["evidence"]); n += 1
    return n


# --------------------------------------------------------------------------- render
def md_table(headers, rows):
    def c(x):
        return str(x).replace("|", "\\|").replace("\n", " ")
    out = ["| " + " | ".join(headers) + " |", "|" + "|".join("---" for _ in headers) + "|"]
    out += ["| " + " | ".join(c(x) for x in r) + " |" for r in rows]
    return "\n".join(out)


def er_diagram(claims, sample_counts):
    lines = ["erDiagram"]
    names = {t["id"]: t["id"].upper() for t in claims["doc_types"]}
    attrs = {
        "content": [("string", "uri", "PK"), ("string_array", "collections", ""), ("json_or_xml", "headers", ""), ("triple_array", "triples", ""), ("json_or_xml", "instance", "")],
        "archived": [("string", "uri", "PK"), ("string", "collection_mdm_archived", "")],
        "merged": [("string", "uri", "PK"), ("string", "headers_id", ""), ("string_array", "headers_merges_document_uri", "FK"), ("string", "headers_merge_options_value", "FK"), ("json_or_xml", "instance", "")],
        "match_options": [("string", "uri", "PK"), ("string", "name", ""), ("xml", "property_defs", ""), ("xml", "scoring", ""), ("xml", "thresholds", "")],
        "merge_options": [("string", "uri", "PK"), ("string", "name", ""), ("string", "match_options", "FK"), ("xml", "property_defs", ""), ("xml", "merging", "")],
        "notification": [("string", "uri", "PK"), ("dateTime", "meta_dateTime", ""), ("string", "meta_user", ""), ("string", "meta_status", ""), ("string", "threshold_label", ""), ("string_array", "document_uris", "FK")],
        "audit": [("string", "uri", "PK"), ("string", "new_uri", "FK"), ("string_array", "previous_uri", "FK"), ("string", "activity_type", ""), ("dateTime", "wasGeneratedBy_time", ""), ("xml", "hadMember_entities", "")],
        "block": [("iri", "subject_uri", "FK"), ("iri", "predicate_match_block", ""), ("iri", "object_uri", "FK")],
        "dictionary": [("string", "uri", "PK"), ("string_array", "words", "")],
        "thesaurus": [("string", "uri", "PK"), ("xml", "entries", "")],
        "entity_model": [("string", "title", ""), ("string", "version", ""), ("json", "definitions", "")],
    }
    for t in claims["doc_types"]:
        lines.append("  %s {" % names[t["id"]])
        for ty, n, k in attrs[t["id"]]:
            lines.append("    %s %s%s" % (ty, n, " " + k if k else ""))
        lines.append("  }")
    for r in claims["relationships"]:
        lines.append('  %s %s %s : "%s"' % (names[r["from"]], r["card"], names[r["to"]], r["label"]))
    return "\n".join(lines)


def main():
    os.makedirs(OUT, exist_ok=True)
    claims = json.load(open(os.path.join(HERE, "model_claims.json"), encoding="utf-8"))
    n_claims = resolve_claims(claims)
    mods = load_modules()
    config = scan_config()
    consts, dirs, literal_colls = scan_constants(mods)
    access, unattributed, dynamic, entry, funcs, callers = scan_access(mods, claims)
    triples, sparql, graphs = scan_triples(mods, consts, funcs, callers)
    shapes, inventory, units, shadowed, embedded, problems = scan_samples()

    type_names = {t["id"]: t["name"] for t in claims["doc_types"]}
    type_names["raw_record"] = "Raw source record (not yet in an envelope)"
    sample_counts = defaultdict(lambda: defaultdict(int))
    for e in inventory:
        sample_counts[e["doc_type"]][e["format"]] += 1
    fields = {"%s/%s" % k: sh.rows() for k, sh in sorted(shapes.items())}

    summary = OrderedDict([
        ("modules_scanned", len(mods)),
        ("module_lines", sum(m.raw.count("\n") for m in mods)),
        ("functions", sum(len([f for f in m.funcs if f["name"] != "(module body)"]) for m in mods)),
        ("document_types", len(claims["doc_types"])),
        ("collection_constants", len([c for c in consts.values() if c["name"].endswith("-COLL")])),
        ("collection_constants_unused", len([c for c in consts.values() if c["name"].endswith("-COLL") and not c["uses"]])),
        ("config_files", len(config["main"])),
        ("config_settings", sum(len(c["settings"]) for c in config["main"])),
        ("range_indexes", len(config["indexes"])),
        ("db_calls_attributed", len({(a["module"], a["line"], a["op"]) for a in access})),
        ("db_calls_attributed_by_hand_label", len({(a["module"], a["line"], a["op"]) for a in access if a["basis"] == "label"})),
        ("db_calls_unattributed", len(unattributed)),
        ("dynamic_dispatch_sites", len(dynamic)),
        ("triple_constructions", len(triples)),
        ("distinct_predicates_written", len({t["predicate"] for t in triples})),
        ("triple_constructions_never_called", len([t for t in triples if t["references_outside_defining_module"] == 0])),
        ("sparql_queries", len(sparql)),
        ("embedded_predicates_in_samples", len(embedded)),
        ("sample_files", len(inventory)),
        ("sample_files_unparseable", len(problems)),
        ("sample_load_units", len(units)),
        ("sample_load_units_shadowed_by_duplicate_uri", len(shadowed)),
        ("distinct_field_paths", sum(len(v) for v in fields.values())),
        ("claims_with_verified_evidence", n_claims),
    ])
    model = OrderedDict([
        ("summary", summary),
        ("doc_types", claims["doc_types"]),
        ("relationships", claims["relationships"]),
        ("sample_counts", sample_counts),
        ("fields_observed", fields),
        ("collections", list(consts.values())),
        ("uri_directories", dirs),
        ("collection_literals_outside_constants", literal_colls),
        ("config", config),
        ("access", access),
        ("access_unattributed", unattributed),
        ("dynamic_dispatch", dynamic),
        ("entry_points", entry),
        ("triples_written", triples),
        ("sparql_queries", sparql),
        ("named_graphs", graphs),
        ("embedded_predicates", {k: dict(v) for k, v in sorted(embedded.items())}),
        ("namespaces", {v: k for k, v in NS.items()}),
        ("unparseable_samples", problems),
    ])
    with open(os.path.join(OUT, "as-is-model.json"), "w", encoding="utf-8") as f:
        json.dump(model, f, indent=1, sort_keys=False, ensure_ascii=False, default=lambda o: sorted(o) if isinstance(o, set) else dict(o))
        f.write("\n")
    with open(os.path.join(OUT, "sample-inventory.json"), "w", encoding="utf-8") as f:
        json.dump({"files": inventory, "load_units": units, "shadowed": shadowed}, f, indent=1, ensure_ascii=False); f.write("\n")
    with open(os.path.join(OUT, "fields.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["doc_type", "format", "path", "types_observed", "cardinality", "max_observed", "sample_docs_with_path", "occurrences"])
        for k, rows in fields.items():
            for r in rows:
                w.writerow(k.split("/") + [r["path"], r["types"], r["cardinality"], r["max_observed"], r["docs"], r["occurrences"]])
    er = er_diagram(claims, sample_counts)
    with open(os.path.join(OUT, "er-diagram.mmd"), "w", encoding="utf-8") as f:
        f.write(er + "\n")

    # ---------------- markdown
    L = []
    A = L.append
    A("# As-is data model (generated)\n")
    A("Generated by `docs/schema/scripts/scan_as_is.py`. Do not edit by hand; re-run the script.\n")
    A("## 1. Scan summary\n")
    A(md_table(["measure", "value"], summary.items()))
    A("\n## 2. Entity-relationship diagram\n")
    A("Relationships are by URI or name stored inside documents. MarkLogic enforces none of them.\n")
    A("```mermaid\n" + er + "\n```\n")
    A(md_table(["from", "to", "stored in", "evidence"], [(r["from"], r["to"], r["label"], "`%s`" % r["evidence"]) for r in claims["relationships"]]))
    A("\n## 3. Document types\n")
    by_type = defaultdict(list)
    for a in access:
        by_type[a["type"]].append(a)
    for t in claims["doc_types"]:
        A("### 3.%d %s (`%s`)\n" % (claims["doc_types"].index(t) + 1, t["name"], t["id"]))
        sc = sample_counts.get(t["id"], {})
        A("- Format: %s" % t["format"])
        A("- Sample files in repo: %s" % (", ".join("%d %s" % (n, f) for f, n in sorted(sc.items())) or "0 (shape taken from the code that constructs it)"))
        for k, title in (("collections", "Collections"), ("uri", "URI convention"), ("permissions", "Permissions")):
            if not t[k]:
                A("- %s: not determined from this repo" % title)
            for c in t[k]:
                A("- %s: %s (`%s`)" % (title, c["claim"], c["evidence"]))
        A("")
        if t.get("fields"):
            A("Fields (from the constructing code):\n")
            A(md_table(["path", "type", "cardinality", "note", "evidence"], [(f["path"], f["type"], f["card"], f["note"], "`%s`" % f["evidence"]) for f in t["fields"]]))
            A("")
        for fmt in ("xml", "json"):
            rows = fields.get("%s/%s" % (t["id"], fmt))
            if rows:
                A("<details><summary>Fields observed in %d %s sample file(s): %d paths</summary>\n" % (sc.get(fmt, 0), fmt.upper(), len(rows)))
                A(md_table(["path", "types observed", "cardinality", "files", "occurrences"], [(r["path"], r["types"], r["cardinality"], r["docs"], r["occurrences"]) for r in rows]))
                A("\n</details>\n")
        acc = by_type.get(t["id"], [])
        for kind, title in (("W", "Written by"), ("R", "Read by"), ("L", "Locked by")):
            mm = defaultdict(list)
            for a in acc:
                if a["kind"] == kind:
                    mm[a["module"]].append("%s:%d%s" % (a["op"], a["line"], {"args": "", "function": "*", "label": "+"}[a["basis"]]))
            if mm:
                A("%s:\n" % title)
                A(md_table(["module", "calls (op:line)"], [(m, ", ".join(sorted(set(v), key=lambda s: (int(re.search(r":(\d+)", s).group(1)), s)))) for m, v in sorted(mm.items())]))
                A("")
        if not acc:
            A("No direct database call in src/main was attributed to this type.\n")
    A("Call attribution: unmarked = the call's own arguments name the type; `*` = inferred from the enclosing function, which mentions exactly one type; `+` = hand label in `scripts/model_claims.json` (`call_labels`), listed below.\n")
    A(md_table(["module", "line", "op", "types", "why"], sorted({(a["module"], a["line"], a["op"], ", ".join(sorted(x["type"] for x in access if (x["module"], x["line"], x["op"]) == (a["module"], a["line"], a["op"]))), a["note"]) for a in access if a["basis"] == "label"})))
    A("")
    rr = fields.get("raw_record/xml", []), fields.get("raw_record/json", [])
    A("### 3.%d Raw source records (`raw_record`)\n" % (len(claims["doc_types"]) + 1))
    A("Files under `examples/*/data` and CSV test data that are not yet wrapped in an envelope. They are inputs to the example ingest flows, not documents the core modules read. %s\n" % ", ".join("%d %s" % (n, f) for f, n in sorted(sample_counts.get("raw_record", {}).items())))
    for fmt, rows in zip(("xml", "json"), rr):
        if rows:
            A("<details><summary>%s: %d paths</summary>\n" % (fmt.upper(), len(rows)))
            A(md_table(["path", "types observed", "cardinality", "files"], [(r["path"], r["types"], r["cardinality"], r["docs"]) for r in rows]))
            A("\n</details>\n")
    for e in inventory:
        if e.get("csv_columns"):
            A("- `%s`: %d rows, columns %s" % (e["file"], e["csv_rows"], ", ".join(e["csv_columns"])))
    A("\n## 4. Collections and URI directories\n")
    A(md_table(["constant", "value", "declared", "uses in src/main"], [(c["name"], c["value"], "constants.xqy:%d" % c["line"], len(c["uses"])) for c in consts.values() if c["name"].endswith("-COLL")]))
    A("\nCollection-like literals used without a constant:\n")
    A(md_table(["literal", "at"], [(c["value"], c["at"]) for c in literal_colls]) if literal_colls else "none")
    A("\nURI directories:\n")
    A(md_table(["value", "variable", "at"], [(d["value"], d["variable"], "%s:%d" % (d["file"][len(MOD_ROOT) + 1:], d["line"])) for d in dirs]))
    A("\n## 5. Database settings and indexes\n")
    for c in config["main"]:
        A("`%s`\n" % c["file"])
        A(md_table(["setting", "value"], [(s["key"], json.dumps(s["value"])) for s in c["settings"]]))
        A("")
    A("Search options (`%s`): %s\n" % (config["search_options"][0]["file"], json.dumps({k: v for k, v in config["search_options"][0].items() if k != "file"})) if config["search_options"] else "")
    A("Index-related settings in the example projects (not deployed by the core project):\n")
    A(md_table(["file", "settings"], [(e["file"], json.dumps(e["settings"])) for e in config["examples"]]))
    A("\n## 6. Triples\n")
    A("### 6.1 Triples constructed with `sem:triple` in src/main\n")
    A(md_table(["predicate", "subject", "object", "at", "insert call on the call path", "references to top caller(s) outside the defining module"],
               [(t["predicate"], t["subject"], t["object"], "%s:%d" % (t["module"].split("/")[-2] + "/" + t["module"].split("/")[-1], t["line"]), t["persisted_by"], "%d (%s)" % (t["references_outside_defining_module"], ", ".join(t["top_callers"]))) for t in triples]))
    A("\nNamed graphs: " + (", ".join("`%s` (%s)" % (g["graph"], g["at"]) for g in graphs) or "none"))
    A("\n### 6.2 SPARQL queries (reads)\n")
    A(md_table(["at", "IRIs in query", "bound constants"], [("%s:%d" % (s["module"], s["line"]), "<br>".join(s["iris"]) or "(none: variable predicates)", ", ".join(s["variables_bound"])) for s in sparql]))
    A("\n### 6.3 Predicates embedded in sample documents\n")
    A(md_table(["predicate", "occurrences by doc type/format"], [(k, json.dumps(dict(v))) for k, v in sorted(embedded.items())]))
    A("\n## 7. REST and trigger entry points: document types reached\n")
    A("R = read, W = write, L = lock; followed through statically resolvable calls only.\n")
    tids = [t["id"] for t in claims["doc_types"]]
    A(md_table(["entry module"] + tids, [[e["module"]] + [e["reaches"].get(t, "") for t in tids] for e in entry]))
    A("\n## 8. Not determined by this scan\n")
    A("- %d database calls could not be attributed to a document type (generic helpers that take any URI):\n" % len(unattributed))
    A(md_table(["module", "function", "op", "line", "reason"], [(u["module"], u["function"], u["op"], u["line"], u["reason"]) for u in unattributed]))
    A("\n- %d dynamic dispatch sites (functions looked up by name at run time, e.g. custom algorithms named in options). Their reads and writes are not followed:\n" % len(dynamic))
    dd = defaultdict(list)
    for d in dynamic:
        dd[d["module"]].append("%s:%d" % (d["op"], d["line"]))
    A(md_table(["module", "sites"], [(m, ", ".join(v)) for m, v in sorted(dd.items())]))
    unused = [c for c in consts.values() if c["name"].endswith("-COLL") and not c["uses"]]
    A("\n- Collection constants declared but never used in src/main: %s" % (", ".join("`%s` (%s)" % (c["name"], c["value"]) for c in unused) or "none"))
    A("- Document types with no sample file in the repo: %s" % ", ".join(t["id"] for t in claims["doc_types"] if not sample_counts.get(t["id"]) and t["fields_source"] != "none"))
    A("- Field types and cardinalities in the sample tables are what the %d sample files show, not a declared schema." % len(inventory))
    A("- Permissions: every write uses `xdmp:default-permissions()`; the roles that produces depend on the deploying user's default permissions, which are not in src/main.")
    with open(os.path.join(OUT, "AS-IS.md"), "w", encoding="utf-8") as f:
        f.write("\n".join(L) + "\n")
    print(json.dumps(summary, indent=1))


if __name__ == "__main__":
    main()
