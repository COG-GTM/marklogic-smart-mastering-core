#!/usr/bin/env bash
# Runs the whole flow from the command line against throwaway PostgreSQL and OpenSearch containers:
# profile -> contract -> load -> serve -> a few consumer requests. Writes everything under out/.
# Needs: JDK 21+, Maven, Docker, curl. Run from migration/schema-discovery.
set -euo pipefail
cd "$(dirname "$0")/.."

JAR=target/schema-discovery-0.1.0.jar
PG_PORT=${PG_PORT:-55432}
OS_PORT=${OS_PORT:-59200}
API_PORT=${API_PORT:-58080}
PG_PASSWORD=local-demo-only

# always rebuilt: an existing jar may predate the sources
mvn -q -B -DskipTests package

cleanup() {
  [ -n "${API_PID:-}" ] && kill "$API_PID" 2>/dev/null || true
  docker rm -f sd-demo-postgres sd-demo-opensearch >/dev/null 2>&1 || true
}
trap cleanup EXIT
cleanup

docker run -d --name sd-demo-postgres -p "127.0.0.1:$PG_PORT:5432" -e POSTGRES_USER=sd -e POSTGRES_PASSWORD=$PG_PASSWORD \
  -e POSTGRES_DB=sd postgres:16-alpine >/dev/null
docker run -d --name sd-demo-opensearch -p "127.0.0.1:$OS_PORT:9200" -e discovery.type=single-node \
  -e DISABLE_SECURITY_PLUGIN=true -e DISABLE_INSTALL_DEMO_CONFIG=true \
  -e OPENSEARCH_JAVA_OPTS="-Xms512m -Xmx512m" opensearchproject/opensearch:2.19.1 >/dev/null
until docker exec sd-demo-postgres pg_isready -U sd >/dev/null 2>&1; do sleep 1; done
until curl -fs "localhost:$OS_PORT/_cluster/health?wait_for_status=yellow&timeout=5s" >/dev/null; do sleep 2; done

for corpus in repo synthetic; do
  echo "== profile $corpus" >&2
  java -jar "$JAR" profile --corpus "corpora/$corpus/corpus.json" --out "out/$corpus" >/dev/null
  echo "== contract $corpus" >&2
  java -jar "$JAR" contract --profile "out/$corpus/profile.json" --decisions "corpora/$corpus/decisions.json" \
    --out "out/$corpus/contract" >/dev/null
  echo "== load $corpus" >&2
  SD_JDBC_PASSWORD=$PG_PASSWORD java -jar "$JAR" load --corpus "corpora/$corpus/corpus.json" --decisions "corpora/$corpus/decisions.json" \
    --jdbc-url "jdbc:postgresql://localhost:$PG_PORT/sd" --jdbc-user sd \
    --opensearch-url "http://localhost:$OS_PORT" > "out/$corpus/load-summary.json"
  java -jar "$JAR" ddl --decisions "corpora/$corpus/decisions.json" > "out/$corpus/schema.sql"
done

echo "== serve" >&2
SPRING_DATASOURCE_PASSWORD=$PG_PASSWORD java -jar "$JAR" serve --server.port="$API_PORT" --server.address=127.0.0.1 \
  --spring.datasource.url="jdbc:postgresql://localhost:$PG_PORT/sd" --spring.datasource.username=sd \
  --sd.opensearch-url="http://localhost:$OS_PORT" \
  > out/api-server.log 2>&1 &
API_PID=$!
until curl -fs "localhost:$API_PORT/api/entities" >/dev/null; do sleep 1; done

curl -fs "localhost:$API_PORT/v3/api-docs" | python3 -m json.tool > out/openapi.json

{
  req() { echo "### GET $1"; curl -s "localhost:$API_PORT$1" | python3 -m json.tool; echo; }
  req "/api/entities"
  req "/api/entities/incident/records?q=overheating&filter=status:open&limit=2"
  req "/api/entities/organization/records?q=Excepteur%20deserunt&filter=name:Besto&limit=1"
  req "/api/rejects?entity=incident"
  req "/api/rejects?entity=person&reason=CARDINALITY"
  echo "### GET /api/entities/incident/dictionary  (load status only)"
  curl -s "localhost:$API_PORT/api/entities/incident/dictionary" | python3 -c 'import json,sys; print(json.dumps(json.load(sys.stdin)["load"], indent=4))'
} > out/api-requests.txt
echo "done: see out/" >&2
