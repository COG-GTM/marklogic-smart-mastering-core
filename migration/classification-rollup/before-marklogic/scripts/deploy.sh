#!/usr/bin/env bash
# SYNTHETIC EXAMPLE. Deploys the rollup trigger and its tests to a throwaway
# MarkLogic using only curl (no Gradle, independent of the repository build).
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/env.sh

echo "== databases and app server"
for db in "$CONTENT_DB" "$TRIGGERS_DB" "$MODULES_DB"; do
  manage_post /manage/v2/forests "{\"forest-name\":\"${db}-1\"}"
  manage_post /manage/v2/databases "{\"database-name\":\"${db}\",\"forest\":[\"${db}-1\"]}"
done
mlcurl -f -o /dev/null -X PUT -H 'Content-Type: application/json' \
  -d "{\"triggers-database\":\"${TRIGGERS_DB}\"}" \
  "${ML_MANAGE}/manage/v2/databases/${CONTENT_DB}/properties"
manage_post "/manage/v2/servers?group-id=Default&server-type=http" \
  "{\"server-name\":\"${TEST_SERVER}\",\"port\":${TEST_PORT},\"root\":\"/\",\"content-database\":\"${CONTENT_DB}\",\"modules-database\":\"${MODULES_DB}\",\"authentication\":\"digest\"}"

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
  load_module "$f" "/test/suites/classification-rollup/test-data/$(basename "$f")"
done

echo "== triggers"
eval_xquery "$TRIGGERS_DB" scripts/install-triggers.xqy
wait_for_server
echo "deployed"
