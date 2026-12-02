package org.example.synthetic.xdr;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes in domain A. Every change adds an outbox row in the same transaction,
 * which replaces the content processing trigger that queued a document for
 * Flexible Replication: a change can never be committed without being queued.
 */
@Service
public class RecordService {
    private final JdbcTemplate domainA;
    private final TransactionTemplate domainATx;

    public RecordService(@Qualifier("domainA") JdbcTemplate domainA,
            @Qualifier("domainATx") TransactionTemplate domainATx) {
        this.domainA = domainA;
        this.domainATx = domainATx;
    }

    public void put(String id, String title, String marking, boolean releaseHold, String internalNotes) {
        domainATx.executeWithoutResult(status -> {
            domainA.update("""
                    INSERT INTO record (id, title, marking, release_hold, internal_notes) VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE SET title = EXCLUDED.title, marking = EXCLUDED.marking,
                        release_hold = EXCLUDED.release_hold, internal_notes = EXCLUDED.internal_notes
                    """, id, title, marking, releaseHold, internalNotes);
            domainA.update("INSERT INTO outbox (record_id) VALUES (?)", id);
        });
    }

    public void delete(String id) {
        domainATx.executeWithoutResult(status -> {
            if (domainA.update("DELETE FROM record WHERE id = ?", id) > 0) {
                domainA.update("INSERT INTO outbox (record_id) VALUES (?)", id);
            }
        });
    }
}
