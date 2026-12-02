#!/usr/bin/env bash
# SYNTHETIC EXAMPLE. Deploys two databases ("domain A" and "domain B"), a
# Flexible Replication push from A to B with the release filter, and the tests,
# to a throwaway MarkLogic using only curl (independent of the repository build).
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/env.sh

echo "== databases and app servers"
for db in "$SOURCE_DB" "$TARGET_DB" "$TRIGGERS_DB" "$MODULES_DB"; do
  manage_post /manage/v2/forests "{\"forest-name\":\"${db}-1\"}"
  manage_post /manage/v2/databases "{\"database-name\":\"${db}\",\"forest\":[\"${db}-1\"]}"
done
mlcurl -f -o /dev/null -X PUT -H 'Content-Type: application/json' \
  -d "{\"triggers-database\":\"${TRIGGERS_DB}\"}" \
  "${ML_MANAGE}/manage/v2/databases/${SOURCE_DB}/properties"
manage_post "/manage/v2/servers?group-id=Default&server-type=http" \
  "{\"server-name\":\"${TEST_SERVER}\",\"port\":${TEST_PORT},\"root\":\"/\",\"content-database\":\"${SOURCE_DB}\",\"modules-database\":\"${MODULES_DB}\",\"authentication\":\"digest\"}"
# Domain B's inbound endpoint: the stock Flexible Replication apply modules.
manage_post "/manage/v2/servers?group-id=Default&server-type=http" \
  "{\"server-name\":\"${APPLY_SERVER}\",\"port\":${APPLY_PORT},\"root\":\"FlexRep/\",\"content-database\":\"${TARGET_DB}\",\"authentication\":\"digest\"}"

eval_xquery "$SOURCE_DB" scripts/configure-databases.xqy

echo "== marklogic-unit-test ${UNIT_TEST_VERSION} modules"
mkdir -p build
jar="build/marklogic-unit-test-modules-${UNIT_TEST_VERSION}.jar"
[ -f "$jar" ] || curl -sSfL -o "$jar" \
  "${MAVEN_REPO}/com/marklogic/marklogic-unit-test-modules/${UNIT_TEST_VERSION}/marklogic-unit-test-modules-${UNIT_TEST_VERSION}.jar"
rm -rf build/unit-test && mkdir -p build/unit-test && unzip -q "$jar" -d build/unit-test
( cd build/unit-test/marklogic-unit-test-modules/ml-modules/root && find . -type f | sed 's|^\./||' ) | while read -r f; do
  load_module "build/unit-test/marklogic-unit-test-modules/ml-modules/root/$f" "/$f"
done

echo "== application and test modules"
for root in src/main/ml-modules/root src/test/ml-modules/root; do
  ( cd "$root" && find . -type f | sed 's|^\./||' ) | while read -r f; do
    load_module "$root/$f" "/$f"
  done
done

echo "== shared scenarios (same files the Java tests read)"
for f in ../scenarios/*.json; do
  load_module "$f" "/test/suites/cross-domain-replication/test-data/$(basename "$f")"
done

echo "== content processing domain and pipelines (triggers database)"
eval_xquery "$TRIGGERS_DB" scripts/install-cpf.xqy
echo "== flexible replication configuration (domain A)"
# The push credentials are stored in the replication configuration, never in a file.
# They are sent on stdin so that they do not show up in the process list.
json_string() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }
printf '{"apply-url":"http://localhost:%s/","push-user":"%s","push-password":"%s"}' \
    "$APPLY_PORT" "$(json_string "$ML_USER")" "$(json_string "$ML_PASSWORD")" |
  mlcurl -f -X POST --data-urlencode "xquery@scripts/install-flexrep.xqy" --data-urlencode "vars@-" \
    "${ML_REST}/v1/eval?database=${SOURCE_DB}"
wait_for_server
echo "deployed"
