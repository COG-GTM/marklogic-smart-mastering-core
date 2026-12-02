#!/usr/bin/env python3
"""Load the repo's existing sample data into the to-be PostgreSQL schema and OpenSearch indexes.

Input : docs/schema/as-is/sample-inventory.json (written by scripts/scan_as_is.py) and the
        files it lists.  Nothing is invented: URIs come from the inventory, and what the files
        do not carry (collections, permissions) is either assigned by a stated rule or left empty.
Output: /out/load-report.json (counts, failures, reconciliation checks).

Run through docker compose (see validate.sh); needs psycopg 3 and network access to both stores.
"""
import csv, hashlib, json, os, re, sys, urllib.request, urllib.error
import xml.etree.ElementTree as ET
from collections import Counter, OrderedDict
from datetime import datetime, timezone

import psycopg
from psycopg.types.json import Jsonb

REPO = os.environ.get("REPO", "/repo")
OUT = os.environ.get("OUT", "/out")
OS_URL = os.environ["OPENSEARCH_URL"].rstrip("/")
SEM = "{http://marklogic.com/semantics}"
XML_NS = "{http://www.w3.org/XML/1998/namespace}"


def local(tag):
    return tag.split("}")[-1]


def xml_to_json(el):
    """Canonical JSON for an XML element: local names, attributes as '@name', repeated siblings
    as arrays, empty elements as null.  Namespaces are dropped here; the verbatim XML is kept
    in the source_xml column (open decision OD-01)."""
    kids = list(el)
    text = (el.text or "").strip()
    if not kids and not el.attrib:
        return text if text else None
    out = OrderedDict()
    for k, v in el.attrib.items():
        out["@" + local(k)] = v
    for k in kids:
        name, val = local(k.tag), xml_to_json(k)
        if name in out:
            if not isinstance(out[name], list) or out.get("\0list_" + name) is None:
                out[name] = [out[name]]
                out["\0list_" + name] = True
            out[name].append(val)
        else:
            out[name] = val
    for k in [k for k in out if k.startswith("\0")]:
        del out[k]
    if text:
        out["#text"] = text
    return out


def as_list(v):
    return [] if v is None else v if isinstance(v, list) else [v]


def parse_ts(v):
    if not isinstance(v, str):
        return None
    m = re.fullmatch(r"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(\.\d+)?(Z|[+-]\d\d:\d\d)?", v.strip())
    if not m:
        return None
    frac = (m.group(2) or "")[:7]
    tz = "+00:00" if m.group(3) in (None, "Z") else m.group(3)
    return datetime.fromisoformat(m.group(1) + (frac + "000000")[:7] + tz) if frac else datetime.fromisoformat(m.group(1) + tz)


def num(v):
    try:
        return float(v) if v is not None and str(v).strip() != "" else None
    except ValueError:
        return None


def leaves(v, key=None):
    """(key, scalar) for every scalar under v."""
    if isinstance(v, dict):
        for k, x in v.items():
            yield from leaves(x, k)
    elif isinstance(v, list):
        for x in v:
            yield from leaves(x, key)
    elif v is not None:
        yield key, v


def find_triples_json(v):
    if isinstance(v, dict):
        if "subject" in v and "predicate" in v:
            yield v
        else:
            for x in v.values():
                yield from find_triples_json(x)
    elif isinstance(v, list):
        for x in v:
            yield from find_triples_json(x)


class Loader:
    def __init__(self, conn):
        self.conn = conn
        self.loaded, self.failed = Counter(), []
        self.os_docs = []
        self.rules = [
            "collections: the sample files carry no collection membership; every envelope document is given 'mdm-content' (the application default), plus 'mdm-merged' when headers/merges is present",
            "permissions: the sample files carry no permissions; document_permission is left empty",
            "options name: '<group>/<file name>' because the same file stem is reused across suites; the as-is name is the URI stem chosen at save time",
            "XML to JSON: local names, '@attr', repeated siblings as arrays, empty elements as null; verbatim XML kept in source_xml",
        ]

    # ------------------------------------------------------------------ envelope documents
    def content(self, u, text):
        fmt = u["format"]
        if fmt == "xml":
            root = ET.fromstring(text.encode("utf-8"))
            part = {local(c.tag): c for c in root}
            headers = xml_to_json(part["headers"]) if "headers" in part else None
            headers = headers if isinstance(headers, dict) else {}
            src = headers.get("sources")
            if isinstance(src, dict) and set(src) <= {"source"}:
                headers["sources"] = as_list(src.get("source"))        # same shape as the JSON envelope
            instance = xml_to_json(part["instance"]) if "instance" in part else None
            attachments = xml_to_json(part["attachments"]) if "attachments" in part else None
            triples = []
            for t in root.iter(SEM + "triple"):
                o = t.find(SEM + "object")
                triples.append({"subject": (t.findtext(SEM + "subject") or "").strip(), "predicate": (t.findtext(SEM + "predicate") or "").strip(),
                                "object": ((o.text if o is not None else "") or "").strip(),
                                "datatype": o.get("datatype") if o is not None else None, "lang": o.get(XML_NS + "lang") if o is not None else None})
            headers.pop("triples", None)
        else:
            env = json.loads(text)["envelope"]
            headers = env.get("headers") if isinstance(env.get("headers"), dict) else {}
            if isinstance(headers.get("sources"), dict):
                headers["sources"] = [headers["sources"]]
            instance, attachments = env.get("instance"), env.get("attachments")
            triples = []
            for t in find_triples_json({k: v for k, v in env.items() if k in ("triple", "triples")}):
                o = t.get("object")
                triples.append({"subject": str(t["subject"]), "predicate": str(t["predicate"]),
                                "object": str(o.get("value")) if isinstance(o, dict) else str(o),
                                "datatype": o.get("datatype") if isinstance(o, dict) else None, "lang": o.get("lang") if isinstance(o, dict) else None})
        instance = instance if isinstance(instance, dict) else {}
        info = instance.get("info") if isinstance(instance.get("info"), dict) else {}
        merges = headers.get("merges")
        kind = "merged" if merges else "content"
        collections = ["mdm-content"] + (["mdm-merged"] if merges else [])
        cur = self.conn.cursor()
        cur.execute("""INSERT INTO mdm.document (uri, kind, source_format, entity_title, entity_version, headers, instance, attachments, source_xml, content_sha256)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s::xml,%s) RETURNING document_id""",
                    (u["uri"], kind, fmt, info.get("title"), None if info.get("version") is None else str(info.get("version")),
                     Jsonb(headers), Jsonb(instance), None if attachments is None else Jsonb(attachments),
                     text if fmt == "xml" else None, hashlib.sha256(text.encode("utf-8")).hexdigest()))
        did = cur.fetchone()[0]
        for c in collections:
            cur.execute("INSERT INTO mdm.document_collection VALUES (%s,%s)", (did, c))
        ids = [str(x) for x in as_list(headers.get("id")) if x is not None]
        for i, x in enumerate(ids):
            cur.execute("INSERT INTO mdm.document_header_id VALUES (%s,%s,%s)", (did, i, x))
        sources = [s for s in as_list(headers.get("sources")) if isinstance(s, dict)]
        for i, s in enumerate(sources):
            known = {"name", "import-id", "user", "dateTime"}
            cur.execute("INSERT INTO mdm.document_source VALUES (%s,%s,%s,%s,%s,%s,%s,%s)",
                        (did, i, s.get("name"), s.get("import-id"), s.get("user"), parse_ts(s.get("dateTime")),
                         s.get("dateTime") if isinstance(s.get("dateTime"), str) else None, Jsonb({k: v for k, v in s.items() if k not in known})))
        for i, t in enumerate(triples):
            cur.execute("INSERT INTO mdm.document_triple (document_id, ordinal, subject, predicate, object, object_datatype, object_lang) VALUES (%s,%s,%s,%s,%s,%s,%s)",
                        (did, i, t["subject"], t["predicate"], t["object"], t["datatype"], t["lang"]))
        if merges:
            mo = headers.get("merge-options")
            ref = mo.get("value") if isinstance(mo, dict) else None
            cur.execute("INSERT INTO mdm.merge (document_id, merge_id, merge_options_uri) VALUES (%s,%s,%s)", (did, ids[0] if ids else u["uri"], ref))
            for m in as_list(merges.get("document-uri") if isinstance(merges, dict) and "document-uri" in merges and not isinstance(merges.get("document-uri"), str) else merges):
                if isinstance(m, dict):
                    cur.execute("INSERT INTO mdm.merge_member (document_id, source_uri, last_merge) VALUES (%s,%s,%s) ON CONFLICT DO NOTHING",
                                (did, m.get("document-uri") or m.get("#text"), parse_ts(m.get("last-merge") or m.get("@last-merge"))))
        self.os_docs.append({"_id": u["uri"], "uri": u["uri"], "kind": kind, "lifecycle": "active", "source_format": fmt, "collections": collections,
                             "entity_title": info.get("title"), "entity_version": None if info.get("version") is None else str(info.get("version")),
                             "header_ids": ids,
                             "sources": [{k: v for k, v in (("name", s.get("name")), ("import_id", s.get("import-id")), ("user", s.get("user")),
                                                            ("ts", parse_ts(s.get("dateTime")).isoformat() if parse_ts(s.get("dateTime")) else None)) if v} for s in sources],
                             "triples": [{k: v for k, v in t.items() if k != "lang" and v is not None} for t in triples],
                             "headers": headers, "instance": instance,
                             "all_text": " ".join(str(v) for _, v in leaves(instance)),
                             "updated_at": datetime.now(timezone.utc).isoformat()})

    # ------------------------------------------------------------------ options
    def options(self, u, text, table):
        fmt, name = u["format"], "%s/%s" % (u["group"], os.path.basename(u["file"]))
        cur = self.conn.cursor()
        props, thresholds, extra = [], [], {}
        if fmt == "xml":
            root = ET.fromstring(text.encode("utf-8"))
            opts = xml_to_json(root) or {}
            for p in root.iter():
                if local(p.tag) == "property" and (p.attrib or list(p)) and local(root.tag) == "options":
                    parent_ok = any(local(x.tag) == "property-defs" and p in list(x) for x in root.iter())
                    if not parent_ok:
                        continue
                    ref = next((c for c in p if local(c.tag).endswith("-reference")), None)
                    props.append((p.get("name"), p.get("namespace"), p.get("localname"), p.get("path"),
                                  None if ref is None else {"type": local(ref.tag), **{local(c.tag): (c.text or "").strip() for c in ref}}))
            for t in root.iter():
                if local(t.tag) == "threshold":
                    g = lambda n: t.get(n) if t.get(n) is not None else next(((c.text or "").strip() for c in t if local(c.tag) == n), None)
                    thresholds.append((g("label"), num(g("above")), g("action")))
            ft = lambda n: next(((e.text or "").strip() for e in root.iter() if local(e.tag) == n and (e.text or "").strip()), None)
            extra = {"target_entity": ft("target-entity"), "max_scan": ft("max-scan"), "match_options": next(((c.text or "").strip() or None for c in root if local(c.tag) == "match-options"), None)}
        else:
            opts = json.loads(text).get("options") or {}
            pd = opts.get("propertyDefs") or {}
            for p in as_list(pd.get("property")) + as_list(pd.get("properties")):
                if isinstance(p, dict):
                    props.append((p.get("name"), p.get("namespace"), p.get("localname"), p.get("path"), p.get("indexReferences")))
            th = opts.get("thresholds")
            for t in as_list(th.get("threshold") if isinstance(th, dict) else th):
                if isinstance(t, dict):
                    thresholds.append((t.get("label"), num(t.get("above")), t.get("action")))
            tun = opts.get("tuning") if isinstance(opts.get("tuning"), dict) else {}
            extra = {"target_entity": opts.get("targetEntity"), "max_scan": tun.get("maxScan"), "match_options": opts.get("matchOptions")}
        if table == "match_options":
            ms = extra["max_scan"]
            cur.execute("INSERT INTO mdm.match_options (name, uri, source_format, target_entity, max_scan, options, source_xml) VALUES (%s,%s,%s,%s,%s,%s,%s::xml)",
                        (name, u["uri"], fmt, extra["target_entity"] if isinstance(extra["target_entity"], str) else None,
                         int(ms) if ms is not None and str(ms).isdigit() else None, Jsonb(opts), text if fmt == "xml" else None))
            for i, p in enumerate(props):
                cur.execute("INSERT INTO mdm.match_property VALUES (%s,%s,%s,%s,%s,%s,%s)", (name, i) + p[:4] + (None if p[4] is None else Jsonb(p[4]),))
            for i, t in enumerate(thresholds):
                cur.execute("INSERT INTO mdm.match_threshold VALUES (%s,%s,%s,%s,%s)", (name, i) + t)
        else:
            mo = extra["match_options"]
            cur.execute("INSERT INTO mdm.merge_options (name, uri, source_format, match_options_name, options, source_xml) VALUES (%s,%s,%s,%s,%s,%s::xml)",
                        (name, u["uri"], fmt, mo if isinstance(mo, str) and mo else None, Jsonb(opts), text if fmt == "xml" else None))
            for i, p in enumerate(props):
                cur.execute("INSERT INTO mdm.merge_property VALUES (%s,%s,%s,%s,%s,%s)", (name, i) + p[:4])

    def thesaurus(self, u, text):
        root = ET.fromstring(text.encode("utf-8"))
        cur = self.conn.cursor()
        cur.execute("INSERT INTO mdm.thesaurus VALUES (%s,%s::xml)", (u["uri"], text))
        ft = lambda el, n: next(((c.text or "").strip() for c in el if local(c.tag) == n), None)
        for i, e in enumerate(x for x in root if local(x.tag) == "entry"):
            cur.execute("INSERT INTO mdm.thesaurus_entry VALUES (%s,%s,%s,%s)", (u["uri"], i, ft(e, "term") or "", ft(e, "part-of-speech")))
            for j, s in enumerate(x for x in e if local(x.tag) == "synonym"):
                cur.execute("INSERT INTO mdm.thesaurus_synonym VALUES (%s,%s,%s,%s,%s)", (u["uri"], i, j, ft(s, "term") or "", ft(s, "part-of-speech")))

    def entity_model(self, u, text):
        d = json.loads(text)
        info = d.get("info") or {}
        self.conn.execute("INSERT INTO mdm.entity_model VALUES (%s,%s,%s,%s)", (u["uri"], info.get("title"), None if info.get("version") is None else str(info.get("version")), Jsonb(d)))

    def raw(self, u, text):
        if u["format"] == "xml":
            root = ET.fromstring(text.encode("utf-8"))
            payload = {local(root.tag): xml_to_json(root)}
        else:
            payload = json.loads(text)
        self.conn.execute("INSERT INTO mdm.staging_record VALUES (%s,%s,%s,%s::xml,%s)",
                          (u["uri"], u["format"], Jsonb(payload), text if u["format"] == "xml" else None, hashlib.sha256(text.encode("utf-8")).hexdigest()))

    def unit(self, u):
        text = open(os.path.join(REPO, u["file"]), encoding="utf-8").read()
        dt = u["doc_type"]
        try:
            with self.conn.transaction():
                n = len(self.os_docs)
                try:
                    {"content": self.content, "match_options": lambda a, b: self.options(a, b, "match_options"),
                     "merge_options": lambda a, b: self.options(a, b, "merge_options"), "thesaurus": self.thesaurus,
                     "entity_model": self.entity_model, "raw_record": self.raw}[dt](u, text)
                except Exception:
                    del self.os_docs[n:]
                    raise
            self.loaded[dt + "/" + u["format"]] += 1
        except Exception as e:                                   # recorded, never hidden
            self.failed.append({"uri": u["uri"], "file": u["file"], "doc_type": dt, "error": "%s: %s" % (type(e).__name__, str(e)[:300])})


def os_call(method, path, body=None, ndjson=False):
    data = None
    if body is not None:
        data = body.encode("utf-8") if ndjson else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(OS_URL + path, data=data, method=method,
                                 headers={"Content-Type": "application/x-ndjson" if ndjson else "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def main():
    inv = json.load(open(os.path.join(REPO, "docs/schema/as-is/sample-inventory.json"), encoding="utf-8"))
    report = OrderedDict()
    with psycopg.connect(autocommit=True) as conn:
        ld = Loader(conn)
        for u in inv["load_units"]:
            ld.unit(u)
        # CSV test data: one staging record per row
        csv_rows = 0
        for e in inv["files"]:
            if e["format"] == "csv":
                text = open(os.path.join(REPO, e["file"]), encoding="utf-8").read()
                for i, row in enumerate(csv.DictReader(text.splitlines()), 1):
                    conn.execute("INSERT INTO mdm.staging_record VALUES (%s,'csv',%s,NULL,%s)",
                                 ("/repo/%s#row=%d" % (e["file"], i), Jsonb(row), hashlib.sha256(json.dumps(row, sort_keys=True).encode()).hexdigest()))
                    csv_rows += 1
        # ---------------- OpenSearch
        localnames = [r[0] for r in conn.execute("SELECT DISTINCT localname FROM mdm.match_property WHERE localname IS NOT NULL AND localname <> '' ORDER BY 1")]
        os_failed, os_ok = [], 0
        for i in range(0, len(ld.os_docs), 100):
            lines = []
            for d in ld.os_docs[i:i + 100]:
                d = dict(d)
                _id = d.pop("_id")
                mv = {}
                for k, v in leaves(d["instance"]):
                    if k in localnames:
                        mv.setdefault(k, []).append(str(v))
                d["match_values"] = mv
                lines += [json.dumps({"index": {"_index": "mdm-content", "_id": _id}}), json.dumps({k: v for k, v in d.items() if v is not None})]
            st, res = os_call("POST", "/_bulk", "\n".join(lines) + "\n", ndjson=True)
            for it in res.get("items", []):
                if it["index"].get("error"):
                    os_failed.append({"uri": it["index"]["_id"], "error": json.dumps(it["index"]["error"])[:300]})
                else:
                    os_ok += 1
            if st >= 300 and not res.get("items"):
                os_failed.append({"uri": "(bulk request)", "error": json.dumps(res)[:300]})
        os_call("POST", "/_refresh")

        # ---------------- counts
        tables = [r[0] for r in conn.execute("SELECT table_name FROM information_schema.tables WHERE table_schema='mdm' AND table_type='BASE TABLE' ORDER BY 1")]
        pg_counts = OrderedDict((t, conn.execute('SELECT count(*) FROM mdm."%s"' % t).fetchone()[0]) for t in tables)
        os_counts = OrderedDict()
        for ix in ("mdm-content", "mdm-notification", "mdm-audit"):
            os_counts[ix] = os_call("GET", "/%s/_count" % ix)[1].get("count")

        # ---------------- reconciliation
        units = Counter(u["doc_type"] for u in inv["load_units"])
        checks = []
        def check(name, expected, actual):
            checks.append(OrderedDict([("check", name), ("expected", expected), ("actual", actual), ("pass", expected == actual)]))
        check("load units that failed to load into PostgreSQL", 0, len(ld.failed))
        check("mdm.document rows = content load units", units["content"], pg_counts["document"])
        check("mdm.match_options rows = match_options load units", units["match_options"], pg_counts["match_options"])
        check("mdm.merge_options rows = merge_options load units", units["merge_options"], pg_counts["merge_options"])
        check("mdm.thesaurus rows = thesaurus load units", units["thesaurus"], pg_counts["thesaurus"])
        check("mdm.entity_model rows = entity_model load units", units["entity_model"], pg_counts["entity_model"])
        check("mdm.staging_record rows = raw_record load units + CSV rows", units["raw_record"] + csv_rows, pg_counts["staging_record"])
        sha = {e["file"]: e["sha256"] for e in inv["files"]}
        by_uri = {u["uri"]: u for u in inv["load_units"]}
        bad = sum(1 for uri, h in conn.execute("SELECT uri, content_sha256 FROM mdm.document") if sha[by_uri[uri]["file"]] != h.strip())
        check("documents whose stored sha256 differs from the scanner's sha256 of the source file", 0, bad)
        # independent count of embedded triples: text match on the source files, not the parser
        exp_triples = 0
        for u in inv["load_units"]:
            if u["doc_type"] == "content":
                t = open(os.path.join(REPO, u["file"]), encoding="utf-8").read()
                exp_triples += len(re.findall(r"<(?:\w+:)?predicate[\s>]", t)) if u["format"] == "xml" else len(re.findall(r'"predicate"\s*:', t))
        check("mdm.document_triple rows = predicate occurrences in the source text", exp_triples, pg_counts["document_triple"])
        # XML kept verbatim: canonical form out of PostgreSQL equals canonical form of the file
        diff = 0
        for uri, x in conn.execute("SELECT uri, source_xml::text FROM mdm.document WHERE source_format='xml'"):
            src = open(os.path.join(REPO, by_uri[uri]["file"]), encoding="utf-8").read()
            if ET.canonicalize(x) != ET.canonicalize(src):
                diff += 1
        check("XML documents whose source_xml is not canonically equal to the source file", 0, diff)
        check("documents rejected by OpenSearch bulk indexing", 0, len(os_failed))
        check("mdm-content documents in OpenSearch = mdm.document rows", pg_counts["document"], os_counts["mdm-content"])
        # same question asked of both stores
        pg_n = conn.execute("""SELECT count(*) FROM mdm.document WHERE jsonb_path_exists(instance, '$.**.PersonSurName ? (@ like_regex "^jones$" flag "i")')""").fetchone()[0]
        os_n = os_call("POST", "/mdm-content/_count", {"query": {"term": {"match_values.PersonSurName": "jOnEs"}}})[1].get("count")
        check("documents with PersonSurName = 'jones' ignoring case: OpenSearch term query on match_values.PersonSurName = PostgreSQL jsonpath", pg_n, os_n)
        pg_t = conn.execute("SELECT count(DISTINCT document_id) FROM mdm.document_triple WHERE predicate = 'http://marklogic.com/sm-core/lives-in'").fetchone()[0]
        os_t = os_call("POST", "/mdm-content/_count", {"query": {"nested": {"path": "triples", "query": {"term": {"triples.predicate": "http://marklogic.com/sm-core/lives-in"}}}}})[1].get("count")
        check("documents with a lives-in triple: OpenSearch nested query = PostgreSQL", pg_t, os_t)

        report["generated_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        report["versions"] = {"postgresql": conn.execute("SHOW server_version").fetchone()[0], "opensearch": os_call("GET", "/")[1].get("version", {}).get("number")}
        report["loader_rules"] = ld.rules
        report["load_units"] = dict(sorted(Counter(u["doc_type"] + "/" + u["format"] for u in inv["load_units"]).items()))
        report["load_units_total"] = len(inv["load_units"])
        report["csv_rows"] = csv_rows
        report["loaded"] = dict(sorted(ld.loaded.items()))
        report["loaded_total"] = sum(ld.loaded.values())
        report["failed"] = ld.failed
        report["postgres_row_counts"] = pg_counts
        report["postgres_tables"] = len(tables)
        report["postgres_tables_with_rows"] = sum(1 for v in pg_counts.values() if v)
        report["postgres_tables_without_sample_data"] = [t for t, v in pg_counts.items() if not v]
        report["opensearch_doc_counts"] = os_counts
        report["opensearch_indexed"] = os_ok
        report["opensearch_failed"] = os_failed
        report["opensearch_match_value_fields"] = localnames
        report["documents_by_format"] = dict(conn.execute("SELECT source_format, count(*) FROM mdm.document GROUP BY 1 ORDER BY 1").fetchall())
        report["documents_by_entity_title"] = {str(k): v for k, v in conn.execute("SELECT coalesce(entity_title,'(none)'), count(*) FROM mdm.document GROUP BY 1 ORDER BY 1").fetchall()}
        report["source_timestamps"] = dict(zip(("rows", "parsed", "raw_only"), conn.execute("SELECT count(*), count(source_ts), count(*) FILTER (WHERE source_ts IS NULL AND source_ts_raw IS NOT NULL) FROM mdm.document_source").fetchone()))
        report["merge_options_match_reference"] = dict(zip(("with_reference", "reference_resolves_to_a_loaded_match_options_name"), conn.execute("SELECT count(match_options_name), count(*) FILTER (WHERE match_options_name IN (SELECT name FROM mdm.match_options)) FROM mdm.merge_options").fetchone()))
        report["checks"] = checks
        report["checks_passed"] = sum(1 for c in checks if c["pass"])
        report["checks_total"] = len(checks)
    with open(os.path.join(OUT, "load-report.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, indent=1); f.write("\n")
    print(json.dumps({k: report[k] for k in ("loaded_total", "load_units_total", "checks_passed", "checks_total")}))
    for c in report["checks"]:
        print("%s  %s  expected=%s actual=%s" % ("PASS" if c["pass"] else "FAIL", c["check"], c["expected"], c["actual"]))
    sys.exit(0 if report["checks_passed"] == report["checks_total"] else 1)


if __name__ == "__main__":
    main()
