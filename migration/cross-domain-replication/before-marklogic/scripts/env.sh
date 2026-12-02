#!/usr/bin/env bash
# SYNTHETIC EXAMPLE. Connection settings for a throwaway local MarkLogic.
export ML_HOST="${ML_HOST:-localhost}"
export ML_USER="${ML_USER:-admin}"
export ML_PASSWORD="${ML_PASSWORD:?set ML_PASSWORD to the admin password of the throwaway MarkLogic}"
export ML_MANAGE="http://${ML_HOST}:8002"
export ML_REST="http://${ML_HOST}:8000"
export SOURCE_DB=xdr-domain-a
export TARGET_DB=xdr-domain-b
export APPLY_SERVER=xdr-domain-b-apply
# Domain B receives pushes on this port. The tests simulate an outage by pointing
# the push at port 8019, where nothing listens.
export APPLY_PORT="${APPLY_PORT:-8012}"
export TRIGGERS_DB=xdr-triggers
export MODULES_DB=xdr-modules
export TEST_SERVER=xdr-test
export TEST_PORT="${TEST_PORT:-8011}"
export UNIT_TEST_VERSION=1.5.0
export MAVEN_REPO="${MAVEN_REPO:-https://repo1.maven.org/maven2}"

# The credentials go to curl through a config file descriptor, not its arguments,
# so that they do not show up in the process list.
curl_quote() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }
mlcurl() {
  curl -sS --anyauth -K <(printf 'user = "%s"\n' "$(curl_quote "${ML_USER}:${ML_PASSWORD}")") "$@"
}

ML_SCRATCH="$(mktemp -d)"
trap 'rm -rf "$ML_SCRATCH"' EXIT

# manage_post <path> <json>; tolerates "already exists" so deploy is re-runnable
manage_post() {
  local code
  code=$(mlcurl -o "$ML_SCRATCH/manage.out" -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d "$2" "${ML_MANAGE}$1")
  case "$code" in
    2*) ;;
    400) grep -q -i -e 'already exists' -e 'DUPLICATE' -e 'in use' "$ML_SCRATCH/manage.out" || { cat "$ML_SCRATCH/manage.out"; return 1; } ;;
    *) cat "$ML_SCRATCH/manage.out"; return 1 ;;
  esac
}

# load_module <local file> <module uri>
load_module() {
  mlcurl -o /dev/null -f -X PUT --data-binary "@$1" -H 'Content-Type: application/octet-stream' \
    "${ML_REST}/v1/documents?database=${MODULES_DB}&uri=$2&perm:rest-reader=read&perm:rest-reader=execute"
}

# eval_xquery <database> <file>
eval_xquery() {
  mlcurl -f -X POST --data-urlencode "xquery@$2" "${ML_REST}/v1/eval?database=$1"
}

wait_for_server() {
  for _ in $(seq 1 60); do
    if mlcurl -o /dev/null -f "http://${ML_HOST}:${TEST_PORT}/test/default.xqy?func=list" 2>/dev/null; then return 0; fi
    sleep 1
  done
  echo "test app server on port ${TEST_PORT} did not come up" >&2; return 1
}
