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

    /** Only the fields that may cross are parameters; internal notes cannot be passed in. */
    public void upsert(long sourceSeq, String id, String title, String marking) {
        domainBTx.executeWithoutResult(status -> {
            if (receipt(sourceSeq, id, "UPSERT")) {
                // The receipts outlive a deleted copy, so a change older than that delete is recognised too.
                domainB.update("""
                        INSERT INTO record (id, title, marking, source_seq)
                        SELECT ?, ?, ?, ?
                         WHERE NOT EXISTS (SELECT 1 FROM applied_change WHERE record_id = ? AND source_seq > ?)
                        ON CONFLICT (id) DO UPDATE SET title = EXCLUDED.title, marking = EXCLUDED.marking,
                            source_seq = EXCLUDED.source_seq
                        WHERE record.source_seq < EXCLUDED.source_seq
                        """, id, title, marking, sourceSeq, id, sourceSeq);
            }
        });
    }

    /**
     * Not gated on the receipt: a recall can carry the same sequence number as the release it
     * undoes (the release reached domain B, domain A did not record it, and the record stopped
     * qualifying before the retry). Deleting twice is harmless; the receipt then reads DELETE,
     * so a redelivered release with that number does not bring the copy back.
     */
    public void delete(long sourceSeq, String id) {
        domainBTx.executeWithoutResult(status -> {
            domainB.update("""
                    INSERT INTO applied_change (source_seq, record_id, op) VALUES (?, ?, 'DELETE')
                    ON CONFLICT (source_seq) DO UPDATE SET op = 'DELETE', applied_at = now()
                    """, sourceSeq, id);
            domainB.update("DELETE FROM record WHERE id = ? AND source_seq <= ?", id, sourceSeq);
        });
    }

    private boolean receipt(long sourceSeq, String id, String op) {
        return domainB.update("""
                INSERT INTO applied_change (source_seq, record_id, op) VALUES (?, ?, ?)
                ON CONFLICT (source_seq) DO NOTHING
                """, sourceSeq, id, op) == 1;
    }
}
