#!/usr/bin/env bash
# Prove the to-be schema loads: start PostgreSQL and OpenSearch in Docker, apply the DDL, create
# the indexes, load the repo's sample data, record counts.  Writes docs/schema/validation/output/.
# Usage: docs/schema/validation/validate.sh   (needs docker with the compose plugin)
set -euo pipefail
cd "$(dirname "$0")"
OUT=output
LOG=$OUT/validation-output.txt
mkdir -p "$OUT"
rm -f "$OUT"/load-report.json "$LOG"
dc() { docker compose "$@"; }
say() { printf '\n===== %s =====\n' "$*" | tee -a "$LOG"; }
trap 'dc --profile tools down -v --remove-orphans >/dev/null 2>&1 || true' EXIT

{
  echo "Schema validation run"
  echo "date (UTC): $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "git commit: $(git rev-parse HEAD 2>/dev/null || echo unknown)$(git diff --quiet HEAD -- .. 2>/dev/null || echo ' (docs/schema has uncommitted changes)')"
} | tee "$LOG"

say "1. regenerate the as-is model (scripts/scan_as_is.py)"
python3 ../scripts/scan_as_is.py | tee -a "$LOG"

say "2. start PostgreSQL and OpenSearch"
dc --profile tools down -v --remove-orphans >/dev/null 2>&1 || true
dc up -d --wait postgres opensearch 2>&1 | tail -n 4 | tee -a "$LOG"
dc exec -T postgres psql -U mdm -d mdm -Atc "select version()" | tee -a "$LOG"
dc exec -T opensearch curl -s http://localhost:9200 | python3 -c 'import json,sys; v=json.load(sys.stdin)["version"]; print("OpenSearch", v["number"], "lucene", v["lucene_version"])' | tee -a "$LOG"

say "3. apply the PostgreSQL DDL (to-be/postgres/001_schema.sql)"
dc exec -T postgres psql -U mdm -d mdm -v ON_ERROR_STOP=1 -f /ddl/001_schema.sql 2>&1 | sort | uniq -c | tee -a "$LOG"

say "4. create the OpenSearch indexes (to-be/opensearch/*.json)"
for f in ../to-be/opensearch/*.json; do
  ix=$(basename "$f" .json)
  printf '%s -> ' "$ix" | tee -a "$LOG"
  dc exec -T opensearch curl -s -X PUT "http://localhost:9200/$ix" -H 'Content-Type: application/json' --data-binary @- < "$f" | tee -a "$LOG"
  echo | tee -a "$LOG"
done

say "5. load the repo's sample data (validation/load.py)"
set +e
dc --profile tools run --rm -T loader load.py 2>&1 | tee -a "$LOG"
LOAD_RC=${PIPESTATUS[0]}
set -e

say "6. PostgreSQL row counts after the load"
dc exec -T postgres psql -U mdm -d mdm -f /sql/counts.sql | tee -a "$LOG"

say "7. OpenSearch document counts after the load"
for f in ../to-be/opensearch/*.json; do
  ix=$(basename "$f" .json)
  printf '%s documents: ' "$ix" | tee -a "$LOG"
  dc exec -T opensearch curl -s "http://localhost:9200/$ix/_count" | python3 -c 'import json,sys; print(json.load(sys.stdin)["count"])' | tee -a "$LOG"
done

say "8. constraint smoke test for tables without sample data (synthetic rows, rolled back)"
dc exec -T postgres psql -U mdm -d mdm -At -F ' | ' -f /sql/smoke_constraints.sql 2>&1 | grep -v -e '^SET$' -e '^BEGIN$' -e '^INSERT' -e '^UPDATE' -e '^CREATE' | tee -a "$LOG"
SMOKE_RC=${PIPESTATUS[0]}

say "9. mapping smoke test for indexes without sample data (synthetic documents, deleted afterwards)"
os() { dc exec -T opensearch curl -s -o /dev/null -w '%{http_code}' "$@"; }
OS_RC=0
expect() { # label, expected status, actual status
  if [ "$2" = "$3" ]; then echo "PASS $1 (HTTP $3)" | tee -a "$LOG"; else echo "FAIL $1 (expected $2, got $3)" | tee -a "$LOG"; OS_RC=1; fi
}
expect "mdm-notification accepts a notification shaped like the code writes it" 201 "$(os -X PUT 'http://localhost:9200/mdm-notification/_doc/smoke?refresh=true' -H 'Content-Type: application/json' -d '{"uri":"/com.marklogic.smart-mastering/matcher/notifications/x.xml","threshold_label":"Likely Match","status":"unread","created_at":"2018-04-26T16:40:02.1386Z","created_by":"smoke-user","document_uris":["/smoke/a.json","/smoke/b.json"],"collections":["mdm-notification"]}')"
expect "mdm-notification rejects a field that is not in the mapping" 400 "$(os -X PUT 'http://localhost:9200/mdm-notification/_doc/bad' -H 'Content-Type: application/json' -d '{"uri":"/x","not_in_mapping":1}')"
expect "mdm-audit accepts an audit record with property history" 201 "$(os -X PUT 'http://localhost:9200/mdm-audit/_doc/smoke?refresh=true' -H 'Content-Type: application/json' -d '{"uri":"/com.marklogic.smart-mastering/auditing/merge/x.xml","action":"merge","new_uri":"/m.json","previous_uris":["/smoke/a.json"],"activity_id":"a1","agent_user":"smoke-user","occurred_at":"2018-04-26T16:40:02Z","property_values":[{"property_path":"PersonSurName","source_name":"SOURCE1","source_uri":"/smoke/a.json","value":"JONES","algorithm_agent":"algorithm:standard;options:x"}]}')"
expect "mdm-audit rejects a field that is not in the mapping" 400 "$(os -X PUT 'http://localhost:9200/mdm-audit/_doc/bad' -H 'Content-Type: application/json' -d '{"uri":"/x","not_in_mapping":1}')"
expect "delete the synthetic notification" 200 "$(os -X DELETE 'http://localhost:9200/mdm-notification/_doc/smoke?refresh=true')"
expect "delete the synthetic audit record" 200 "$(os -X DELETE 'http://localhost:9200/mdm-audit/_doc/smoke?refresh=true')"

say "result"
if [ "$LOAD_RC" = 0 ] && [ "$SMOKE_RC" = 0 ] && [ "$OS_RC" = 0 ]; then
  echo "VALIDATION PASSED (load rc=$LOAD_RC, sql smoke rc=$SMOKE_RC, opensearch smoke rc=$OS_RC)" | tee -a "$LOG"
else
  echo "VALIDATION FAILED (load rc=$LOAD_RC, sql smoke rc=$SMOKE_RC, opensearch smoke rc=$OS_RC)" | tee -a "$LOG"
  exit 1
fi
