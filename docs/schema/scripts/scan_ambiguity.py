#!/usr/bin/env python3
"""Find ambiguous schema: fields whose type, cardinality, presence, nesting or lexical format
varies between sample documents or between XML and JSON, fields the code reads that no sample
contains, and sample fields the code never names.  Also marks every field as structured or
unstructured (free text).

Reads the repo only; writes only docs/schema/ambiguity/.  Standard library only.

    python3 docs/schema/scripts/scan_ambiguity.py

Rules (all deterministic, see the constants below):
  canonical field key   namespace prefixes dropped, '@' dropped, lower-cased, '-' removed, so
                        XML  matcher:add/@property-name  and JSON  add/propertyName  compare equal
  type                  XML: lexical type of the text; JSON: native type (strings keep a
                        lexical sub-type, e.g. string(integer))
  format                digits -> 9{run length}, letters -> A, other characters kept
  unstructured          some value has >= FREE_TEXT_TOKENS whitespace-separated tokens, or is longer
                        than FREE_TEXT_CHARS characters and has at least 2 tokens (a long single
                        token is an identifier or path, not prose)
  format                only fields whose values are all digits and punctuation are compared
                        (dates, timestamps, versions, fixed-width codes); decimals and integers
                        shorter than MIN_CODE_DIGITS digits are plain numbers, not formats
"""
import csv, json, os, re, sys
import xml.etree.ElementTree as ET
from collections import defaultdict, OrderedDict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import scan_as_is as S

OUT = os.path.join(S.REPO, "docs", "schema", "ambiguity")
FREE_TEXT_TOKENS = 5
FREE_TEXT_CHARS = 60
MAX_FORMATS = 6          # more distinct lexical patterns than this = free-form, not a format conflict
MIN_CODE_DIGITS = 5      # all-digit values shorter than this are counted as numbers, not coded formats
EX = 3                   # example files shown per variant

# what a human has to decide, by kind of ambiguity -> (options for the target model, decision id or "")
RULES = OrderedDict([
    ("type_varies", ("(a) keep the raw value in JSONB and cast when querying; (b) normalise to one type in the loader and reject what does not cast; (c) keep raw plus a typed, nullable search field", "OD-14")),
    ("nesting_varies", ("(a) JSONB keeps both shapes, readers must handle both; (b) normalise to the container shape in the loader", "OD-14")),
    ("format_varies", ("(a) keep the string as loaded; (b) normalise in the loader to one lexical form (ISO-8601 for dates); (c) keep raw and add a normalised search field", "OD-14")),
    ("cardinality_varies", ("(a) always store as an array in JSONB and multi-valued in OpenSearch (default, lossless); (b) enforce a single value and fail on more", "")),
    ("presence_varies", ("(a) nullable / absent in JSONB (default); (b) required with a load-time check", "")),
    ("sometimes_empty", ("(a) store empty as null (default); (b) keep the empty string/element to stay byte-faithful", "")),
    ("xml_json_nesting", ("(a) one canonical JSON shape, XML converted by the loader; (b) keep each document in its source shape and make readers format-aware", "OD-01")),
    ("xml_json_type", ("(a) cast XML text to the JSON native type in the loader; (b) keep text", "OD-14")),
    ("only_in_xml", ("(a) carry in the payload only (default); (b) confirm with production data whether the JSON form also uses it", "")),
    ("only_in_json", ("(a) carry in the payload only (default); (b) confirm with production data whether the XML form also uses it", "")),
    ("code_reads_no_sample", ("(a) model it from the code alone (done where the code constructs it); (b) confirm shape and volume against production data before freezing the DDL", "OD-18")),
    ("code_step_no_sample", ("name read by code without a namespace that identifies the document type (wildcard, attribute, JSON property or unprefixed step) and found in no sample; it may address a request body or an in-memory structure rather than a stored document. Confirm before modelling", "OD-18")),
    ("sample_not_in_code", ("(a) carry in the JSONB payload, not modelled as a column (default); (b) drop at load", "")),
    ("instance_field_not_in_options", ("entity body field that no options sample names as a match or merge property: (a) carry in JSONB and index dynamically (default); (b) promote to a typed column / explicit OpenSearch field per entity type", "")),
])
ALWAYS_HUMAN = {"type_varies", "nesting_varies", "format_varies", "xml_json_nesting", "xml_json_type",
                "code_reads_no_sample", "code_step_no_sample"}


def canon_step(s):
    s = s.split(":")[-1].lstrip("@")
    return s.replace("-", "").lower()


def lexical(v):
    """Lexical pattern of a digits-and-punctuation value, or None when it is not comparable."""
    m = re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?(Z|[+-]\d\d:\d\d)?", v)
    if m:
        return "YYYY-MM-DDThh:mm:ss%s%s" % (".f{%d}" % (len(m.group(1)) - 1) if m.group(1) else "", {None: "", "Z": "Z"}.get(m.group(2), "+hh:mm"))
    if re.search(r"[A-Za-z]", v) or not re.search(r"\d", v):
        return None
    if re.fullmatch(r"-?\d*\.\d+", v):
        return "decimal"
    if re.fullmatch(r"\d+", v) and len(v) < MIN_CODE_DIGITS:
        return "integer(<%d digits)" % MIN_CODE_DIGITS
    return re.sub(r"\d+", lambda x: "9{%d}" % len(x.group(0)), v)


def sing(step):
    return step[:-3] + "y" if step.endswith("ies") else step[:-1] if step.endswith("s") and len(step) > 3 else step


def same_field(a, b):
    """Same field at a different path: equal after singularising steps, or one path is the other
    with wrapper steps removed (same first and last step)."""
    a, b = [sing(x) for x in a.split("/")], [sing(x) for x in b.split("/")]
    if a == b:
        return True
    if a[0] != b[0] or a[-1] != b[-1]:
        return False
    short, long_ = (a, b) if len(a) < len(b) else (b, a)
    it = iter(long_)
    return len(short) < len(long_) and all(x in it for x in short)


class Field:
    def __init__(self, doc_type, display):
        self.doc_type, self.display = doc_type, {}
        self.files = defaultdict(set)                         # fmt -> files
        self.types = defaultdict(lambda: defaultdict(set))    # fmt -> type -> files
        self.shape = defaultdict(lambda: defaultdict(set))    # fmt -> leaf|container -> files
        self.card = defaultdict(lambda: defaultdict(set))     # fmt -> single|multiple -> files
        self.empty = defaultdict(set)
        self.formats = defaultdict(set)                       # lexical pattern -> files
        self.present, self.parents = defaultdict(int), defaultdict(int)
        self.parent_files = defaultdict(set)
        self.max_len = self.max_tokens = self.values = 0
        self.example = ""
        self.digits = self.nonformat = 0
        self.attr = False

    def value(self, v, f):
        v = v.strip()
        self.values += 1
        toks = len(v.split())
        if len(v) > self.max_len:
            self.example = v
        self.max_len, self.max_tokens = max(self.max_len, len(v)), max(self.max_tokens, toks)
        if any(c.isdigit() for c in v):
            self.digits += 1
        p = lexical(v)
        if p is None:
            self.nonformat += 1
        else:
            self.formats[p].add(f)

    def klass(self):
        if not self.values:
            return "container" if any("container" in s for s in self.shape.values()) else "no value in samples"
        return "unstructured" if (self.max_tokens >= FREE_TEXT_TOKENS or (self.max_len > FREE_TEXT_CHARS and self.max_tokens >= 2)) else "structured"


class Scan:
    def __init__(self):
        self.fields = OrderedDict()
        self.names = defaultdict(set)        # family -> sample local names

    def f(self, dt, path, display, fmt):
        key = (dt, "/".join(path))
        if key not in self.fields:
            self.fields[key] = Field(dt, display)
        self.fields[key].display.setdefault(fmt, display)
        return self.fields[key]

    def xml(self, dt, el, path, disp, file, sibs=1):
        fl = self.f(dt, path, disp, "xml")
        fl.files["xml"].add(file)
        fl.card["xml"]["multiple" if sibs > 1 else "single"].add(file)
        kids = list(el)
        text = (el.text or "").strip()
        if kids:
            fl.shape["xml"]["container"].add(file)
        else:
            fl.shape["xml"]["leaf"].add(file)
            if text:
                fl.types["xml"][S.vtype(text)].add(file); fl.value(text, file)
            else:
                fl.empty["xml"].add(file)
        groups = OrderedDict()
        for k in kids:
            groups.setdefault(S.qn(k.tag), []).append(k)
        children = [(n, ks) for n, ks in groups.items()] + [("@" + S.qn(a), None) for a in el.attrib]
        self._presence(dt, path, [canon_step(n) for n, _ in children], "xml", file)
        for a, v in el.attrib.items():
            n = "@" + S.qn(a)
            af = self.f(dt, path + [canon_step(n)], disp + "/" + n, "xml")
            af.attr = True
            af.files["xml"].add(file); af.card["xml"]["single"].add(file); af.shape["xml"]["leaf"].add(file)
            if v.strip():
                af.types["xml"][S.vtype(v)].add(file); af.value(v, file)
            else:
                af.empty["xml"].add(file)
        for n, ks in groups.items():
            for k in ks:
                self.xml(dt, k, path + [canon_step(n)], disp + "/" + n, file, len(ks))

    def json(self, dt, v, path, disp, file, in_array=False):
        fl = self.f(dt, path, disp, "json")
        fl.files["json"].add(file)
        fl.card["json"]["multiple" if in_array else "single"].add(file)
        if isinstance(v, dict):
            fl.shape["json"]["container"].add(file)
            keys = list(v)
            if dt == "entity_model" and path and path[-1] in ("definitions", "properties"):
                for k in keys:                       # keys are entity / property names (data), not fields
                    self.json(dt, v[k], path + ["*"], disp + "/*", file)
                self._presence(dt, path, ["*"] if keys else [], "json", file)
                return
            self._presence(dt, path, [canon_step(k) for k in keys], "json", file)
            for k in keys:
                x = v[k]
                if isinstance(x, list):
                    cf = self.f(dt, path + [canon_step(k)], disp + "/" + k, "json")
                    cf.files["json"].add(file)
                    if not x:
                        cf.empty["json"].add(file); cf.card["json"]["multiple"].add(file)
                    for i in x:
                        self.json(dt, i, path + [canon_step(k)], disp + "/" + k, file, True)
                else:
                    self.json(dt, x, path + [canon_step(k)], disp + "/" + k, file)
        else:
            fl.shape["json"]["leaf"].add(file)
            if v is None or v == "":
                fl.empty["json"].add(file)
            elif isinstance(v, bool):
                fl.types["json"]["boolean"].add(file); fl.value(str(v).lower(), file)
            elif isinstance(v, (int, float)):
                fl.types["json"]["number"].add(file); fl.value(str(v), file)
            else:
                t = S.vtype(v)
                fl.types["json"]["string" if t == "string" else "string(%s)" % t].add(file); fl.value(v, file)

    def _presence(self, dt, path, child_steps, fmt, file):
        fl = self.fields[(dt, "/".join(path))]
        fl._kids = getattr(fl, "_kids", defaultdict(list))
        fl._kids[fmt].append((set(child_steps), file))


def scan_documents():
    sc = Scan()
    inv = S.scan_samples()[1]
    counts = defaultdict(lambda: defaultdict(int))
    for e in inv:
        dt, fmt, p = e["doc_type"], e["format"], e["file"]
        if fmt == "csv" or dt == "unparseable":
            continue
        counts[dt][fmt] += 1
        if fmt == "xml":
            root = ET.fromstring(S.read(p).encode("utf-8"))
            n = S.qn(root.tag)
            sc.xml(dt, root, [canon_step(n)], n, p)
            for el in root.iter():
                sc.names[dt].add(S.qn(el.tag).split(":")[-1])
                for a in el.attrib:
                    sc.names[dt].add(S.qn(a).split(":")[-1])
        else:
            d = json.loads(S.read(p))
            if isinstance(d, dict) and len(d) == 1:
                k = next(iter(d))
                sc.json(dt, d[k], [canon_step(k)], k, p)
            else:
                sc.json(dt, d, ["$"], "$", p)
            def names(v):
                if isinstance(v, dict):
                    for k, x in v.items():
                        sc.names[dt].add(k); names(x)
                elif isinstance(v, list):
                    for x in v:
                        names(x)
            names(d)
    # presence: for each parent instance, which children were there
    kids = defaultdict(list)
    for (dt, key), c in sc.fields.items():
        if "/" in key:
            kids[(dt, key.rsplit("/", 1)[0])].append((key.rsplit("/", 1)[1], c))
    for (dt, key), fl in sc.fields.items():
        for fmt, insts in getattr(fl, "_kids", {}).items():
            for (steps, file) in insts:
                for step, c in kids[(dt, key)]:
                    if fmt in c.files:
                        c.parents[fmt] += 1; c.parent_files[fmt].add(file)
                        if step in steps:
                            c.present[fmt] += 1
    return sc, counts, inv


FAMILY = {"http://marklogic.com/entity-services": "envelope (es)", "http://marklogic.com/smart-mastering": "smart-mastering (sm)",
          "http://marklogic.com/smart-mastering/matcher": "match options", "http://marklogic.com/smart-mastering/merging": "merge options",
          "http://www.w3.org/ns/prov#": "audit (prov)", "http://marklogic.com/smart-mastering/auditing": "audit (auditing)",
          "http://xmlns.com/foaf/0.1/": "audit (foaf)", "http://marklogic.com/semantics": "triples (sem)"}
FAMILY_TYPES = {"envelope (es)": ["content"], "smart-mastering (sm)": ["content"], "match options": ["match_options"],
                "merge options": ["merge_options"], "triples (sem)": ["content"],
                "audit (prov)": [], "audit (auditing)": [], "audit (foaf)": []}
XQ_WORDS = set("text node element attribute document-node object-node array-node number-node boolean-node null-node "
               "self child descendant parent ancestor following preceding binary comment schema-element item".split())


def scan_code_names():
    """Names the application code uses to address parts of stored documents."""
    reads = defaultdict(lambda: defaultdict(set))      # family -> name -> {module:line}
    words = set()
    for m in S.load_modules():
        t = m.text
        words.update(re.findall(r"[A-Za-z_][\w.-]*", t))
        def add(fam, name, pos):
            reads[fam][name].add("%s:%d" % (m.key.split("/")[-1], S.line_of(t, pos)))
        if m.sjs:
            continue
        for mm in re.finditer(r'xs:QName\("([\w.-]+):([\w.-]+)"\)', t):
            fam = FAMILY.get(m.prefix_ns.get(mm.group(1)))
            if fam and not t[:mm.start()].endswith("namespace-uri-from-QName("):
                add(fam, mm.group(2), mm.start())
        for mm in re.finditer(r'(?:cts:json-property-[\w-]+-query|object-node|array-node)\(\s*"([\w.$-]+)"', t):
            add("json property", mm.group(1), mm.start())
        ns = re.sub(r'"[^"]*"|\'[^\']*\'', lambda x: re.sub(r"[^\n]", " ", x.group(0)), t)   # blank string literals
        for mm in re.finditer(r'(?:(?<=[/(|])|(?<=::))\s*(\*|[A-Za-z][\w.-]*):([A-Za-z_][\w.-]*)(?![\w.-]*\s*\()(?![\w.-]*:)', ns):
            pre, name = mm.group(1), mm.group(2)
            if pre == "*":
                add("any namespace (*:)", name, mm.start())
            else:
                fam = FAMILY.get(m.prefix_ns.get(pre))
                if fam:
                    add(fam, name, mm.start())
        for mm in re.finditer(r'@(?:\*:)?([A-Za-z_][\w.-]*)(?![\w.-]*:)', ns):
            add("attribute", mm.group(1), mm.start())
        for mm in re.finditer(r'(?<=[\w)\]*])/([A-Za-z_][\w.-]*)(?![\w.-]*[:(])', ns):
            if mm.group(1) not in XQ_WORDS:
                add("unprefixed step", mm.group(1), mm.start())
    return reads, words


def ex(files):
    fs = sorted(files)
    return "; ".join(os.path.basename(os.path.dirname(os.path.dirname(f))) + "/" + os.path.basename(f) if "/test-data/" in f else f.split("/", 1)[1] for f in fs[:EX]) + (" (+%d more)" % (len(fs) - EX) if len(fs) > EX else "")


def main():
    os.makedirs(OUT, exist_ok=True)
    sc, counts, inv = scan_documents()
    reads, code_words = scan_code_names()

    # names referenced by option samples (property-defs localname / last step of path)
    opt_refs = set()
    for e in inv:
        if e["doc_type"] in ("match_options", "merge_options"):
            t = S.read(e["file"])
            opt_refs.update(re.findall(r'localname"?\s*[=:]\s*"([\w.-]+)"', t))
            for p in re.findall(r'path"?\s*[=:]\s*"([^"]+)"', t):
                opt_refs.add(p.rstrip("/").split("/")[-1].split(":")[-1])
    opt_refs_c = {canon_step(x) for x in opt_refs}

    findings, classes = [], []
    def add(kind, fl, key, evidence, extra_human=False):
        options, od = RULES[kind]
        last = key.split("/")[-1]
        human = kind in ALWAYS_HUMAN or extra_human
        why = ""
        if kind in ("presence_varies", "sometimes_empty", "cardinality_varies") and last in opt_refs_c:
            human, why = True, "named as a match/merge property in an options sample"
            od = od or "OD-14"
        findings.append(OrderedDict([
            ("kind", kind), ("doc_type", fl.doc_type if fl else key.split("|")[0]),
            ("field", " | ".join("%s: %s" % (f, d) for f, d in sorted(fl.display.items())) if fl else key.split("|")[1]),
            ("structure", fl.klass() if fl else ""), ("evidence", evidence), ("options", options),
            ("human_decision", "yes" if human else "no (default applies)"), ("decision", od if human else ""), ("why_human", why)]))

    by_type_leaf = defaultdict(lambda: defaultdict(list))
    for (dt, key), fl in sc.fields.items():
        for fmt in fl.files:
            by_type_leaf[(dt, fmt)][sing(key.split("/")[-1])].append(key)
    for (dt, key), fl in sc.fields.items():
        classes.append(OrderedDict([("doc_type", dt), ("field", " | ".join("%s: %s" % (f, d) for f, d in sorted(fl.display.items()))),
                                    ("class", fl.klass()), ("values", fl.values), ("max_chars", fl.max_len), ("max_tokens", fl.max_tokens),
                                    ("types", "; ".join("%s: %s" % (f, "|".join(sorted(t))) for f, t in sorted(fl.types.items()))),
                                    ("files", len(set().union(*fl.files.values()))),
                                    ("named_in_options_sample", "yes" if key.split("/")[-1] in opt_refs_c else ""),
                                    ("example", fl.example[:60])]))
        for fmt in sorted(fl.files):
            ty = fl.types[fmt]
            # a field with any plain string value is a string; only conflicting non-string types count
            strict = {t: fs for t, fs in ty.items() if not t.startswith("string")}
            native = {t.split("(")[0] for t in ty} if fmt == "json" else set()
            if len(native) > 1 or (len(strict) > 1 and len(strict) == len(ty)):
                add("type_varies", fl, key, "%s: " % fmt + "; ".join("%s in %d file(s) [%s]" % (t, len(fs), ex(fs)) for t, fs in sorted(ty.items())))
            sh = fl.shape[fmt]
            if len(sh) > 1 and (fl.types[fmt] or len(sh["leaf"] - fl.empty[fmt])):
                add("nesting_varies", fl, key, "%s: " % fmt + "; ".join("%s in %d file(s) [%s]" % (t, len(fs), ex(fs)) for t, fs in sorted(sh.items())))
            cd = fl.card[fmt]
            if len(cd) > 1:
                add("cardinality_varies", fl, key, "%s: " % fmt + "; ".join("%s in %d file(s) [%s]" % (t, len(fs), ex(fs)) for t, fs in sorted(cd.items())))
            if fl.parents[fmt] and 0 < fl.present[fmt] < fl.parents[fmt]:
                add("presence_varies", fl, key, "%s: present in %d of %d parent instances across %d file(s); e.g. present in [%s]" % (fmt, fl.present[fmt], fl.parents[fmt], len(fl.parent_files[fmt]), ex(fl.files[fmt])))
            if fl.empty[fmt] and (fl.files[fmt] - fl.empty[fmt]):
                add("sometimes_empty", fl, key, "%s: empty in %d file(s) [%s], has a value in %d" % (fmt, len(fl.empty[fmt]), ex(fl.empty[fmt]), len(fl.files[fmt] - fl.empty[fmt])))
        if 1 < len(fl.formats) <= MAX_FORMATS and fl.klass() == "structured" and not fl.nonformat:
            add("format_varies", fl, key, "; ".join("`%s` in %d file(s) [%s]" % (p, len(fs), ex(fs)) for p, fs in sorted(fl.formats.items(), key=lambda x: -len(x[1]))))
        # XML vs JSON
        if counts[dt].get("xml") and counts[dt].get("json"):
            fmts = set(fl.files)
            if len(fmts) == 1:
                fmt = next(iter(fmts)); other = "json" if fmt == "xml" else "xml"
                leaf = sing(key.split("/")[-1])
                twins = [k for k in by_type_leaf[(dt, other)].get(leaf, []) if k != key and fmt not in sc.fields[(dt, k)].files and same_field(key, k)]
                if twins:
                    if fmt == "xml":      # report each pair once, from the XML side
                        t = sc.fields[(dt, twins[0])]
                        add("xml_json_nesting", fl, key, "xml path `%s` in %d file(s) [%s]; json path `%s` in %d file(s) [%s]" % (fl.display["xml"], len(fl.files["xml"]), ex(fl.files["xml"]), t.display["json"], len(t.files["json"]), ex(t.files["json"])))
                else:
                    add("only_in_" + fmt, fl, key, "%s: %d of %d %s file(s) [%s]; in 0 of %d %s file(s)" % (fmt, len(fl.files[fmt]), counts[dt][fmt], fmt, ex(fl.files[fmt]), counts[dt][other], other))
            else:
                jt = {t.replace("string(", "").rstrip(")") if t.startswith("string(") else {"number": "number"}.get(t, t) for t in fl.types["json"]}
                native = {t for t in fl.types["json"] if t in ("number", "boolean")}
                if native and fl.types["xml"]:
                    add("xml_json_type", fl, key, "json native %s in %d file(s) [%s]; xml text read as %s in %d file(s)" % ("|".join(sorted(native)), len(fl.files["json"]), ex(fl.files["json"]), "|".join(sorted(fl.types["xml"])), len(fl.files["xml"])))

    # code vs samples
    all_sample_names = set().union(*sc.names.values()) if sc.names else set()
    all_c = {canon_step(n) for n in all_sample_names}
    for fam in sorted(reads):
        for name, where in sorted(reads[fam].items()):
            c = canon_step(name)
            if fam in FAMILY_TYPES:
                pool = set().union(*[sc.names[t] for t in FAMILY_TYPES[fam]]) if FAMILY_TYPES[fam] else set()
                if c in {canon_step(n) for n in pool}:
                    continue
                note = "no sample document of this type exists in the repo" if not FAMILY_TYPES[fam] else "0 of %d sample file(s) of type %s contain it" % (sum(sum(counts[t].values()) for t in FAMILY_TYPES[fam]), "/".join(FAMILY_TYPES[fam]))
                add("code_reads_no_sample", None, "%s|%s" % (fam, name), "read at %s; %s" % (", ".join(sorted(where)[:4]) + (" (+%d)" % (len(where) - 4) if len(where) > 4 else ""), note))
            elif c not in all_c:
                kind = "code_step_no_sample"
                add(kind, None, "%s|%s" % (fam, name), "read at %s; in 0 of %d sample files" % (", ".join(sorted(where)[:4]) + (" (+%d)" % (len(where) - 4) if len(where) > 4 else ""), len(inv)))
    code_c = {canon_step(w) for w in code_words}
    for (dt, key), fl in sc.fields.items():
        if dt in ("raw_record", "entity_model", "thesaurus"):
            continue                                   # not addressed field-by-field by src/main
        last = key.split("/")[-1]
        if last in code_c or last == "*":
            continue
        nfiles = len(set().union(*fl.files.values()))
        if "/instance/" in key + "/":
            if key.endswith("/instance") or last in opt_refs_c or fl.klass() == "container":
                continue
            add("instance_field_not_in_options", fl, key, "in %d sample file(s) [%s]; named by 0 options samples" % (nfiles, ex(set().union(*fl.files.values()))))
            continue
        add("sample_not_in_code", fl, key, "in %d sample file(s) [%s]; name appears nowhere in src/main code%s" % (nfiles, ex(set().union(*fl.files.values())), "; named by an options sample" if last in opt_refs_c else "; named by no options sample"))

    kinds = OrderedDict((k, [f for f in findings if f["kind"] == k]) for k in RULES)
    cls_count = defaultdict(lambda: defaultdict(int))
    for c in classes:
        cls_count[c["doc_type"]][c["class"]] += 1
    summary = OrderedDict([
        ("sample_files_analysed", sum(sum(v.values()) for v in counts.values())),
        ("fields", len(classes)),
        ("fields_structured", sum(1 for c in classes if c["class"] == "structured")),
        ("fields_unstructured", sum(1 for c in classes if c["class"] == "unstructured")),
        ("fields_container", sum(1 for c in classes if c["class"] == "container")),
        ("fields_no_value_in_samples", sum(1 for c in classes if c["class"] == "no value in samples")),
        ("findings", len(findings)),
        ("findings_needing_human_decision", sum(1 for f in findings if f["human_decision"] == "yes")),
        ("by_kind", OrderedDict((k, {"findings": len(v), "human": sum(1 for f in v if f["human_decision"] == "yes")}) for k, v in kinds.items())),
        ("class_by_doc_type", {k: dict(v) for k, v in sorted(cls_count.items())}),
        ("thresholds", {"FREE_TEXT_TOKENS": FREE_TEXT_TOKENS, "FREE_TEXT_CHARS": FREE_TEXT_CHARS, "MAX_FORMATS": MAX_FORMATS}),
    ])
    json.dump({"summary": summary, "findings": findings}, open(os.path.join(OUT, "ambiguity.json"), "w", encoding="utf-8"), indent=1, ensure_ascii=False)
    for name, rows in (("ambiguous-fields.csv", findings), ("field-classification.csv", classes)):
        with open(os.path.join(OUT, name), "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0].keys()), lineterminator="\n")
            w.writeheader(); w.writerows(rows)

    T = S.md_table
    L = ["# Ambiguous schema (generated)\n",
         "Generated by `docs/schema/scripts/scan_ambiguity.py` from the sample documents and `src/main` code. Do not edit by hand.\n",
         "A field is listed when the %d sample documents or the code disagree about it. Open decisions (OD-nn) are in [`../to-be/OPEN-DECISIONS.md`](../to-be/OPEN-DECISIONS.md).\n" % summary["sample_files_analysed"],
         "## Summary\n",
         T(["kind", "findings", "need a human decision", "options for the target model"], [(k, len(v), sum(1 for f in v if f["human_decision"] == "yes"), RULES[k][0]) for k, v in kinds.items()]),
         "\nTotal: %d findings, %d need a human decision.\n" % (summary["findings"], summary["findings_needing_human_decision"]),
         "## Structured vs unstructured\n",
         "Unstructured = some value has at least %d whitespace-separated tokens, or more than %d characters and at least 2 tokens. Every field is listed in [`field-classification.csv`](field-classification.csv).\n" % (FREE_TEXT_TOKENS, FREE_TEXT_CHARS),
         T(["doc type", "structured", "unstructured", "container", "no value in samples"], [(k, v.get("structured", 0), v.get("unstructured", 0), v.get("container", 0), v.get("no value in samples", 0)) for k, v in sorted(cls_count.items())]),
         "\nUnstructured fields (candidates for extraction):\n",
         T(["doc type", "field", "values", "max chars", "max tokens", "files", "example (first 60 chars)"], [(c["doc_type"], c["field"], c["values"], c["max_chars"], c["max_tokens"], c["files"], c["example"]) for c in classes if c["class"] == "unstructured"]),
         ""]
    titles = {"type_varies": "Type varies between documents", "nesting_varies": "Leaf in some documents, container in others",
              "format_varies": "Lexical format varies", "cardinality_varies": "Single in some documents, repeated in others",
              "presence_varies": "Present in some parent instances, absent in others", "sometimes_empty": "Sometimes empty",
              "xml_json_nesting": "Same field at a different path or name in XML and JSON", "xml_json_type": "JSON native type vs XML text",
              "only_in_xml": "Only in XML samples", "only_in_json": "Only in JSON samples",
              "code_reads_no_sample": "Read by code, in no sample document", "code_step_no_sample": "Untyped names read by code, in no sample",
              "sample_not_in_code": "Outside the entity body, in samples, named nowhere in src/main code",
              "instance_field_not_in_options": "Entity body fields no options sample names"}
    for k, v in kinds.items():
        L.append("## %s (`%s`): %d\n" % (titles[k], k, len(v)))
        L.append("Options: %s\n" % RULES[k][0])
        if not v:
            L.append("None found.\n"); continue
        rows = [(f["doc_type"], f["field"], f["structure"], f["evidence"], f["human_decision"] + (" " + f["decision"] if f["decision"] else "") + (": " + f["why_human"] if f["why_human"] else "")) for f in v]
        tbl = T(["doc type / family", "field", "structure", "evidence", "human decision"], rows)
        L.append(tbl + "\n" if len(v) <= 25 else "<details><summary>%d rows</summary>\n\n%s\n\n</details>\n" % (len(v), tbl))
    open(os.path.join(OUT, "AMBIGUOUS-SCHEMA.md"), "w", encoding="utf-8").write("\n".join(L))
    print(json.dumps(summary, indent=1))


if __name__ == "__main__":
    main()
