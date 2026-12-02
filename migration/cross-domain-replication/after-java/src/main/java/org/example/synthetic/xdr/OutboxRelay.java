package org.example.synthetic.xdr;

import java.util.List;
import org.example.synthetic.xdr.ReleaseRules.Decision;
import org.example.synthetic.xdr.ReleaseRules.Policy;
import org.example.synthetic.xdr.ReleaseRules.SourceRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Replaces Flexible Replication's push plus the custom filter module.
 *
 * <p>For each record with a due outbox row, in one domain A transaction:
 * lock the record's pending rows (other relay instances skip them), read the record
 * as it is now, evaluate the release rules, write the audit row, deliver to
 * domain B, then mark the rows done. If delivery fails the rows stay pending with
 * a later next_attempt_at and the error. The audit row is committed on its own,
 * before the delivery is attempted.
 *
 * <p>The rules are evaluated at delivery time against the current record, never
 * against a copy captured when the change was queued, so a record that was raised
 * above the ceiling while its delivery was being retried cannot cross.
 */
@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate domainA;
    private final JdbcTemplate auditLog;
    private final TransactionTemplate domainATx;
    private final TargetGateway target;
    private final String targetName;
    private final int batchSize;
    private final long retryMinMs;
    private final long retryMaxMs;

    public OutboxRelay(@Qualifier("domainA") JdbcTemplate domainA, @Qualifier("domainAAudit") JdbcTemplate auditLog,
            @Qualifier("domainATx") TransactionTemplate domainATx, TargetGateway target,
            @Value("${xdr.relay.target}") String targetName, @Value("${xdr.relay.batch-size}") int batchSize,
            @Value("${xdr.relay.retry-min-ms}") long retryMinMs, @Value("${xdr.relay.retry-max-ms}") long retryMaxMs) {
        this.domainA = domainA;
        this.auditLog = auditLog;
        this.domainATx = domainATx;
        this.target = target;
        this.targetName = targetName;
        this.batchSize = batchSize;
        this.retryMinMs = retryMinMs;
        this.retryMaxMs = retryMaxMs;
    }

    /** One pass over the records that are due. Returns how many records were handled. */
    public int runOnce() {
        List<String> due = domainA.queryForList("""
                SELECT record_id FROM outbox
                 WHERE status = 'PENDING' AND next_attempt_at <= clock_timestamp()
                 GROUP BY record_id ORDER BY MIN(seq) LIMIT ?
                """, String.class, batchSize);
        int handled = 0;
        for (String recordId : due) {
            if (Boolean.TRUE.equals(domainATx.execute(status -> relay(recordId)))) {
                handled++;
            }
        }
        return handled;
    }

    boolean relay(String recordId) {
        // All pending changes of one record are handled together: only its current state matters.
        List<long[]> rows = domainA.query("""
                SELECT seq, attempts, CASE WHEN next_attempt_at <= clock_timestamp() THEN 1 ELSE 0 END FROM outbox
                 WHERE record_id = ? AND status = 'PENDING' ORDER BY seq FOR UPDATE SKIP LOCKED
                """, (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)}, recordId);
        if (rows.stream().noneMatch(r -> r[2] == 1)) {
            return false; // another relay instance has it, or has just tried it and scheduled the retry
        }
        long seq = rows.get(rows.size() - 1)[0];
        // SKIP LOCKED can hand over the newer changes of a record while another relay instance
        // still holds an older one. One relay per record: leave it and come back.
        Integer pending = domainA.queryForObject(
                "SELECT count(*) FROM outbox WHERE record_id = ? AND status = 'PENDING' AND seq <= ?",
                Integer.class, recordId, seq);
        if (pending == null || pending != rows.size()) {
            return false;
        }
        long attempts = rows.stream().mapToLong(r -> r[1]).max().orElse(0) + 1;

        SourceRecord record = domainA.query(
                "SELECT id, title, marking, release_hold, internal_notes FROM record WHERE id = ? FOR SHARE",
                (rs, n) -> new SourceRecord(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                        rs.getString(5)), recordId).stream().findFirst().orElse(null);
        Policy policy = domainA.query("SELECT target, ceiling, redact_notes FROM release_policy WHERE target = ?",
                (rs, n) -> new Policy(rs.getString(1), rs.getString(2), rs.getBoolean(3)), targetName)
                .stream().findFirst().orElse(null);
        // Once a record has been released, every later evaluation that withholds it sends a delete:
        // an earlier delete may not have arrived, and a repeated delete is harmless.
        boolean onTarget = Boolean.TRUE.equals(domainA.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM release_audit WHERE record_id = ? AND target = ? AND outcome = 'RELEASED')
                """, Boolean.class, recordId, targetName));

        Runnable delivery;
        if (record == null) {
            if (!onTarget) {
                return done(recordId, seq); // deleted before it ever crossed: nothing to send, nothing to audit
            }
            audit(recordId, "RECALLED", "deleted-at-source", null, seq);
            delivery = () -> target.delete(seq, recordId);
        } else {
            Decision decision = ReleaseRules.decide(record, policy);
            if (decision.released()) {
                audit(recordId, "RELEASED", decision.rule(), record.marking(), seq);
                delivery = () -> target.upsert(seq, record.id(), record.title(), record.marking());
            } else if (onTarget) {
                audit(recordId, "RECALLED", decision.rule(), record.marking(), seq);
                delivery = () -> target.delete(seq, recordId);
            } else {
                audit(recordId, "WITHHELD", decision.rule(), record.marking(), seq);
                return done(recordId, seq);
            }
        }

        try {
            delivery.run();
        } catch (RuntimeException e) {
            long delayMs = Math.min(retryMaxMs, retryMinMs << Math.min(attempts - 1, 20));
            domainA.update("""
                    UPDATE outbox SET attempts = ?, last_error = ?, last_attempt_at = t.now,
                           next_attempt_at = t.now + (? * interval '1 millisecond')
                      FROM (SELECT clock_timestamp() AS now) t
                     WHERE record_id = ? AND status = 'PENDING' AND seq <= ?
                    """, attempts, String.valueOf(e.getMessage()), delayMs, recordId, seq);
            log.info("delivery of {} failed (attempt {}), retrying in {} ms", recordId, attempts, delayMs);
            return true;
        }
        domainA.update("UPDATE outbox SET attempts = ?, last_attempt_at = clock_timestamp() WHERE record_id = ? AND status = 'PENDING' AND seq <= ?",
                attempts, recordId, seq);
        return done(recordId, seq);
    }

    /** Only rows up to the one that was evaluated: a change committed meanwhile gets its own pass. */
    private boolean done(String recordId, long seq) {
        domainA.update("""
                UPDATE outbox SET status = 'DONE', completed_at = now(), last_error = NULL
                 WHERE record_id = ? AND status = 'PENDING' AND seq <= ?
                """, recordId, seq);
        return true;
    }

    /**
     * Committed before the delivery is attempted. If the relay stops after domain B committed
     * and before domain A did, the RELEASED entry is what tells the next pass that a copy may
     * be on the other side and has to be recalled if the record no longer qualifies.
     */
    private void audit(String recordId, String outcome, String rule, String marking, long seq) {
        auditLog.update("""
                INSERT INTO release_audit (record_id, target, outcome, rule, marking, outbox_seq)
                VALUES (?, ?, ?, ?, ?, ?)
                """, recordId, targetName, outcome, rule, marking, seq);
    }
}
