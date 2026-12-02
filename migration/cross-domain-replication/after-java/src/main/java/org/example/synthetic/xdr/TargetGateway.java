package org.example.synthetic.xdr;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only code that writes to domain B. Each change carries the outbox sequence
 * number it came from; the receipt table makes a redelivery a no-op and the
 * sequence guard stops an older change overwriting a newer one.
 */
@Component
public class TargetGateway {
    private final JdbcTemplate domainB;
    private final TransactionTemplate domainBTx;

    public TargetGateway(@Qualifier("domainB") JdbcTemplate domainB,
            @Qualifier("domainBTx") TransactionTemplate domainBTx) {
        this.domainB = domainB;
        this.domainBTx = domainBTx;
    }

    /*
     * Ordering rule, per record: a change older than the newest one applied is ignored, and a
     * change with the same or a newer sequence number is applied. The same number can arrive
     * twice with a different outcome: a delivery reached domain B, domain A did not record it,
     * and the record or the policy changed before the retry. The retry is the current decision.
     * The receipts outlive a deleted copy, so a change older than that delete is recognised too.
     */

    /** Only the fields that may cross are parameters; internal notes cannot be passed in. */
    public void upsert(long sourceSeq, String id, String title, String marking) {
        domainBTx.executeWithoutResult(status -> {
            lock(id);
            if (!olderThanApplied(sourceSeq, id)) {
                receipt(sourceSeq, id, "UPSERT");
                domainB.update("""
                        INSERT INTO record (id, title, marking, source_seq) VALUES (?, ?, ?, ?)
                        ON CONFLICT (id) DO UPDATE SET title = EXCLUDED.title, marking = EXCLUDED.marking,
                            source_seq = EXCLUDED.source_seq
                        """, id, title, marking, sourceSeq);
            }
        });
    }

    public void delete(long sourceSeq, String id) {
        domainBTx.executeWithoutResult(status -> {
            lock(id);
            if (!olderThanApplied(sourceSeq, id)) {
                receipt(sourceSeq, id, "DELETE");
                domainB.update("DELETE FROM record WHERE id = ?", id);
            }
        });
    }

    /** Two relay instances can deliver different changes of one record at the same moment. */
    private void lock(String id) {
        domainB.query("SELECT pg_advisory_xact_lock(hashtext(?))", rs -> { }, id);
    }

    private boolean olderThanApplied(long sourceSeq, String id) {
        return Boolean.TRUE.equals(domainB.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM applied_change WHERE record_id = ? AND source_seq > ?)",
                Boolean.class, id, sourceSeq));
    }

    private void receipt(long sourceSeq, String id, String op) {
        domainB.update("""
                INSERT INTO applied_change (source_seq, record_id, op) VALUES (?, ?, ?)
                ON CONFLICT (source_seq) DO UPDATE SET op = EXCLUDED.op, applied_at = now()
                """, sourceSeq, id, op);
    }
}
