# Classification rollup: MarkLogic triggers to Java on PostgreSQL

> **SYNTHETIC EXAMPLE.** Everything here was written for this worked example: the code, the
> marking levels (`LEVEL-1` lowest to `LEVEL-4` highest) and all data are made up. It is not
> taken from, and does not describe, any real system or real marking scheme.

```mermaid
flowchart LR
  subgraph before["Before: MarkLogic"]
    direction TB
    W1["Insert, update or delete<br/>a record document"] --> T["Pre-commit trigger<br/>rollup-trigger.xqy"]
    T --> L["rollup-lib.xqy<br/>lock ancestors, recompute<br/>rollup-marking up the chain"]
    L --> D1[("Content database<br/>record + edge documents")]
  end
  subgraph after["After: Java service"]
    direction TB
    W2["PUT / DELETE /records/{id}"] --> S["RecordService<br/>one transaction per write"]
    S --> Q["SELECT ... FOR UPDATE on ancestors,<br/>recompute rollup_marking up the chain"]
    Q --> D2[("PostgreSQL<br/>record table")]
  end
  SC["scenarios/*.json<br/>same steps, same expected rollups"] -. "marklogic-unit-test" .-> before
  SC -. "JUnit + Testcontainers" .-> after
```

## The rule

Every record has its own `marking` and an optional parent. Its `rollup-marking` is the highest
marking of the record and of every record under it, at any depth. It must be correct after
every committed write: a child added, changed, moved to another parent, or removed (removal
can lower every ancestor).

## What is in this directory

| Path | What it is |
|---|---|
| `scenarios/` | 11 synthetic scenarios as JSON: steps (`put`, `delete`, `parallel`) and the rollups expected after them. Both test suites read these files. |
| `before-marklogic/src/main` | The "before": `rollup-trigger.xqy` (pre-commit trigger for create, modify, delete) and `rollup-lib.xqy`. |
| `before-marklogic/src/test` | marklogic-unit-test suite: one module per scenario plus the scenario runner. |
| `before-marklogic/scripts` | `deploy.sh` (databases, modules, triggers) and `run-tests.sh` for a throwaway MarkLogic. |
| `after-java/` | The "after": standalone Spring Boot service (Maven), Flyway schema, JUnit tests with Testcontainers. |

## How each part moves

| MarkLogic | Java on PostgreSQL |
|---|---|
| Pre-commit triggers on the `record` collection | `RecordService.put` / `delete`, the only write path, each in one transaction |
| `rollup-marking` element written by the trigger | `rollup_marking` column; a value sent by a client is ignored |
| Edge document per record, so a delete trigger can still find the old parent | Not needed: the row is read before it is deleted |
| `xdmp:lock-for-update` on each ancestor | `SELECT ... FOR UPDATE` on each ancestor before reading its children |
| A URI can be locked before its document exists | Advisory lock on the record id and parent id, because a row that does not exist yet cannot be locked |
| Cycle check walking parent links, `ROLLUP-CYCLE` | Same walk under an advisory lock taken for moves, `ROLLUP-CYCLE` |
| Unknown marking rejected, `ROLLUP-BADMARKING` | Same error code; markings stored as a rank 1 to 4 |
| `rollup:violations()` recomputes every subtree to find a wrong stored value | `RecordService.violations()`, a recursive query doing the same |

## Scenarios

| Scenario | Covers |
|---|---|
| 01 | Child added raises the parent |
| 02 | Deep hierarchy: a change at the bottom reaches the top |
| 03 | Child marking raised and lowered |
| 04 | Child removed lowers every ancestor |
| 05 | Subtree moved to another parent: old chain lowered, new chain raised |
| 06 | Parent's own marking higher than its children |
| 07 | Child written before its parent; record in the middle deleted |
| 08 | A record cannot become its own ancestor |
| 09 | Unknown marking rejected, nothing changed |
| 10 | Concurrent adds, changes and deletes under one parent |
| 11 | Highest record moved between two branches: their shared ancestors keep their rollup |

The Java suite adds a stress test (several threads adding, changing, moving and deleting
under shared ancestors, then checking `violations()` is empty), races between two writers
that create records at the same moment (a parent and its child, one child under two parents,
two records naming each other as parent) and an HTTP test.

## Running it

MarkLogic side (needs Docker, `curl`, `unzip`; any admin password you choose for the throwaway container):

```bash
docker run -d --name ml-migration -p 8000-8002:8000-8002 -p 8010-8019:8010-8019 \
  -e MARKLOGIC_INIT=true -e MARKLOGIC_ADMIN_USERNAME=admin -e MARKLOGIC_ADMIN_PASSWORD="$ML_PASSWORD" \
  progressofficial/marklogic-db:latest
cd before-marklogic
ML_PASSWORD=... scripts/deploy.sh
ML_PASSWORD=... scripts/run-tests.sh
```

Java side (needs Docker and JDK 21 or later; does not use the repository's Gradle build):

```bash
cd after-java
mvn test
```

## Results

Both sides were run on the same scenario files:

| Side | Runtime | Result |
|---|---|---|
| MarkLogic | MarkLogic 12.1 in Docker (`progressofficial/marklogic-db:latest`) | 11 test modules, 0 failures |
| Java | PostgreSQL 16 through Testcontainers | 20 tests, 0 failures |

## Limits of the example

- One hierarchy, one marking per record. Real marking schemes are usually not a single ordered
  list; a rollup over anything else needs a different combining rule than "highest".
- The HTTP endpoints have no authentication; a real service needs it.
- The Java service serialises moves with one advisory lock. That is simple and safe, and it is
  a throughput limit if moves are frequent.
