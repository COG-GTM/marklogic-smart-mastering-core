#!/usr/bin/env bash
# SYNTHETIC EXAMPLE. Runs the marklogic-unit-test suite over HTTP and prints
# the JUnit XML report. Exits non-zero on any failure or error.
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/env.sh
mkdir -p build
out=build/TEST-cross-domain-replication.xml
mlcurl -f -o "$out" \
  "http://${ML_HOST}:${TEST_PORT}/test/default.xqy?func=run&suite=cross-domain-replication&format=junit&runsuiteteardown=true&runteardown=true"
cat "$out"; echo
tests=$(grep -o '<testcase ' "$out" | wc -l)
bad=$(grep -o -e '<failure' -e '<error' "$out" | wc -l || true)
echo "cross-domain-replication (MarkLogic): ${tests} test modules, ${bad} failures/errors"
[ "$tests" -gt 0 ] && [ "$bad" -eq 0 ]
