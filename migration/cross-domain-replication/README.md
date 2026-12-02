# Cross-domain replication: Flexible Replication filter to an outbox relay on PostgreSQL

> **SYNTHETIC EXAMPLE.** Everything here was written for this worked example: the code, the
> marking levels (`LEVEL-1` lowest to `LEVEL-4` highest), the release rules and all data are
> made up. It is not taken from, and does not describe, any real system, network or marking scheme.

```mermaid
flowchart LR
  subgraph before["Before: MarkLogic"]
    direction TB
    A1[("Domain A database")] --> C["CPF + Flexible Replication<br/>queues the changed document"]
    C --> F["release-filter.xqy<br/>release, withhold or recall;<br/>redact; write audit entry"]
    F -- "HTTP push, retried<br/>with backoff" --> B1[("Domain B database")]
    F --> AU1[("Audit documents<br/>in domain A")]
  end
  subgraph after["After: Java service"]
    direction TB
    A2[("Domain A PostgreSQL<br/>record + outbox<br/>in one transaction")] --> R["OutboxRelay<br/>reads the current record,<br/>applies ReleaseRules,<br/>writes audit row"]
    R -- "JDBC, retried<br/>with backoff" --> G["TargetGateway<br/>idempotent apply"]
    G --> B2[("Domain B PostgreSQL")]
    R --> AU2[("release_audit<br/>in domain A")]
  end
  SC["scenarios/*.json<br/>same steps, same expected results"] -. "marklogic-unit-test" .-> before
  SC -. "JUnit + Testcontainers" .-> after
```

## The rules

A record crosses from domain A to domain B only if all of these hold. Anything else is withheld.

1. The target has a release policy (here: ceiling `LEVEL-2`).
2. The record has a marking, and it is one of the known levels.
3. The record has no release hold.
4. The marking is at or below the ceiling.

Also:

- The copy that crosses never contains `internal-notes`.
- If a record that has crossed stops qualifying, or is deleted, its copy in domain B is deleted ("recalled").
- Every evaluation writes an audit entry: `RELEASED`, `WITHHELD` or `RECALLED`, with the rule that decided it.
- A delivery that fails is retried with a growing delay. The rules are evaluated again on every
  attempt, against the record as it is then.

## What is in this directory

| Path | What it is |
|---|---|
| `scenarios/` | 9 synthetic scenarios as JSON: steps (`put`, `delete`, `link` up/down) and what must then be true in domain B, in the audit trail and in the delivery state. Both test suites read these files. |
| `before-marklogic/src/main` | The "before": `release-filter.xqy` (Flexible Replication filter module) and `xdr-lib.xqy` (rules, redaction, audit). |
| `before-marklogic/src/test` | marklogic-unit-test suite: one module per scenario plus the scenario runner. |
| `before-marklogic/scripts` | `deploy.sh` and the XQuery it runs to create two databases, the CPF domain and pipelines, and the Flexible Replication target with the filter. |
| `after-java/` | The "after": standalone Spring Boot service (Maven), Flyway schemas for both domains, JUnit tests with Testcontainers. |

## How each part moves

| MarkLogic | Java on PostgreSQL |
|---|---|
| CPF trigger queues a changed document for Flexible Replication | `RecordService` inserts an `outbox` row in the same transaction as the change |
| Push task (`push-local-forests`), normally a scheduled task | `RelayScheduler` calling `OutboxRelay.runOnce()`; several instances can run (`FOR UPDATE SKIP LOCKED`) |
| Filter module decides per document and per attempt | `ReleaseRules.decide`, called by the relay per attempt on the current row |
| Filter removes `internal-notes` from the document | `TargetGateway.upsert` has no parameter for it and the domain B table has no column for it |
| Filter turns an update into a delete to recall a copy | Relay calls `TargetGateway.delete` |
| Audit documents written in their own transaction | `release_audit` rows, written on their own connection and committed before the delivery is attempted |
| Retry state in document properties (`tries`, `next-try`, `last-error`) | `attempts`, `next_attempt_at`, `last_error` on the outbox row |
| Apply endpoint in domain B (stock Flexible Replication apply) | `applied_change` receipt per outbox sequence number: an identical redelivery changes nothing, a retry that carries a newer decision under the same number replaces the earlier one, a change older than the newest one applied is ignored, and deliveries for one record are serialised |

There is no transaction across the two databases on either platform. The relay commits in
domain B first and in domain A second; a crash in between causes a redelivery, which the
receipt table absorbs. The `RELEASED` audit row is already committed by then, so if the record
has stopped qualifying in the meantime the next pass recalls the copy.

## Scenarios

| Scenario | Covers |
|---|---|
| 01 | At or below the ceiling crosses, without internal notes; an update crosses again |
| 02 | Above the ceiling stays in domain A, audited |
| 03 | **A record that must never cross**: on hold through several edits and a link outage, never released |
| 04 | No marking, unknown marking and wrong-case marking are all withheld |
| 05 | Raised above the ceiling or put on hold after crossing: the copy is recalled; lowered again: it returns |
| 06 | Delete at the source deletes the copy; deleting a record that never crossed sends nothing |
| 07 | **Retry**: link down, delivery fails and is retried at least twice, link up, record arrives |
| 08 | Raised above the ceiling while its delivery is being retried: the releasable version never arrives, and the recall is retried until it does |
| 09 | Deleted while the link is down: the delete is retried until the copy is gone |

The MarkLogic suite adds `10-release-rules.xqy`, which calls the rules and the redaction
directly: any hold value other than `false` withholds, and internal notes are removed at any
depth and from attributes.

The Java suite adds `RelayTest`: backoff delays (50, 100, 200, 400 ms in the test
configuration), redelivery and out-of-order delivery (including a change older than a recall),
a relay interrupted between the two commits, six relay instances at once, a target
with no policy, and a randomised run with four writers, two relays and the link going up and
down, after which domain B must hold exactly the releasable records and nothing that was on
hold may ever have been written there.

In the MarkLogic tests the link is taken down by pointing the push target at a closed port. In
the Java tests the service reaches domain B through a small TCP forwarder that the test closes
and reopens.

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
| MarkLogic | MarkLogic 12.1 in Docker, real Flexible Replication push between two databases | 10 test modules, 0 failures |
| Java | Two PostgreSQL 16 servers through Testcontainers | 19 tests, 0 failures |

## Differences to know about

- **Giving up.** Flexible Replication stops retrying a document once the next delay would
  exceed the target's maximum (300 s here); the document then waits for an operator. The relay
  caps the delay and keeps retrying. Choose deliberately; neither is wrong.
- **Recall after a release.** Neither side can be sure an earlier delete arrived, so once a
  record has been released, every later evaluation that withholds it sends a delete again and
  is audited as `RECALLED`. Deletes are harmless to repeat.
- **Coalescing.** Several quick changes to one record may be evaluated once, on both platforms.
  The audit trail records evaluations, not edits.

## Limits of the example

- Changing a release policy does not re-evaluate records that already crossed, on either side:
  a copy is recalled only when the relay next evaluates its record, which normally means the
  record's next change. A real system has to re-queue
  the affected records when a policy is tightened.
- `deploy.sh` does not install the scheduled task that runs the Flexible Replication push
  unattended. The tests call the push task themselves, so unattended retry on MarkLogic is not
  covered here.
- The scripts talk to MarkLogic over plain HTTP with the admin account. That is for a throwaway
  container on the same machine only.

- Both "domains" run on one machine. A real boundary usually has a guard or one-way transfer
  device between them and the relay would hand files or messages to it instead of opening a
  database connection; the outbox, rules, audit and idempotent apply stay the same.
- One target, one ceiling per target, and one field to redact.
- Search is out of scope here; nothing in this example needs OpenSearch.
