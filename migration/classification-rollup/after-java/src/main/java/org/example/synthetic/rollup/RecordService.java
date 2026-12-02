package org.example.synthetic.rollup;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Replaces the MarkLogic pre-commit trigger: the rollup is recomputed in the same
 * database transaction as the write, so readers never see a parent below its children.
 *
 * <p>Concurrency (READ COMMITTED): a writer first changes its own row, then locks each
 * ancestor ({@code SELECT ... FOR UPDATE}) before reading that ancestor's children.
 * Writers under the same parent therefore queue on the parent row, and the later one
 * always sees the earlier one's committed child. Locks are only taken upward, so plain
 * updates cannot deadlock; moves between parents are serialised with an advisory lock.
 */
@Service
public class RecordService {
    private static final int MAX_ATTEMPTS = 5;
    private static final long STRUCTURE_LOCK = 7_301_001L;
    private static final int ID_LOCK_SPACE = 7_301;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public RecordService(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public RecordView put(String id, String parentId, String title, String markingLabel) {
        Marking marking = Marking.parse(markingLabel);
        if (id == null || id.isBlank()) {
            throw new RollupException("ROLLUP-BADRECORD", "Record id is required");
        }
        String parent = parentId == null || parentId.isBlank() ? null : parentId;
        if (id.equals(parent)) {
            throw new RollupException("ROLLUP-CYCLE", "Record " + id + " would be its own ancestor");
        }
        return withRetry(() -> tx.execute(status -> {
            lockIds(id, parent);
            List<Optional<String>> existing = jdbc.query(
                    "SELECT parent_id FROM record WHERE id = ? FOR UPDATE",
                    (rs, n) -> Optional.ofNullable(rs.getString(1)), id);
            String oldParent = existing.isEmpty() ? null : existing.get(0).orElse(null);
            boolean moved = existing.isEmpty() ? parent != null && hasChildren(id) : !Objects.equals(oldParent, parent);
            if (moved) {
                // Two concurrent moves could each pass the cycle check without seeing the other.
                jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, STRUCTURE_LOCK);
            }
            jdbc.update("""
                    INSERT INTO record (id, parent_id, title, marking, rollup_marking) VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE
                       SET parent_id = EXCLUDED.parent_id, title = EXCLUDED.title, marking = EXCLUDED.marking,
                           rollup_marking = GREATEST(record.rollup_marking, EXCLUDED.marking)
                    """, id, parent, title, marking.rank(), marking.rank());
            if (parent != null) {
                assertNoCycle(id, parent);
            }
            if (existing.isEmpty()) {
                // A parent that arrives late: a writer below it cannot see this row yet and stops
                // its walk at the child. Wait for that writer, then read what it left.
                jdbc.query("SELECT id FROM record WHERE parent_id = ? ORDER BY id FOR UPDATE", rs -> { }, id);
            }
            recomputeUpward(id);
            if (oldParent != null && !oldParent.equals(parent)) {
                recomputeUpward(oldParent);
            }
            return find(id).orElseThrow();
        }));
    }

    /** Children of a deleted record are kept and become top-level records. */
    public boolean delete(String id) {
        return withRetry(() -> tx.execute(status -> {
            lockIds(id);
            List<Optional<String>> existing = jdbc.query(
                    "SELECT parent_id FROM record WHERE id = ? FOR UPDATE",
                    (rs, n) -> Optional.ofNullable(rs.getString(1)), id);
            if (existing.isEmpty()) {
                return false;
            }
            jdbc.update("DELETE FROM record WHERE id = ?", id);
            existing.get(0).ifPresent(this::recomputeUpward);
            return true;
        }));
    }

    public Optional<RecordView> find(String id) {
        return jdbc.query("SELECT id, parent_id, title, marking, rollup_marking FROM record WHERE id = ?",
                (rs, n) -> new RecordView(rs.getString(1), rs.getString(2), rs.getString(3),
                        Marking.ofRank(rs.getInt(4)).label(), Marking.ofRank(rs.getInt(5)).label()), id)
                .stream().findFirst();
    }

    /**
     * Independent check used by the tests: recompute every rollup from scratch over the
     * whole subtree and return the ids whose stored value is wrong.
     */
    public List<String> violations() {
        return jdbc.queryForList("""
                WITH RECURSIVE subtree (root_id, id, marking, path) AS (
                    SELECT id, id, marking, ARRAY[id] FROM record
                    UNION ALL
                    SELECT s.root_id, c.id, c.marking, s.path || c.id
                      FROM subtree s JOIN record c ON c.parent_id = s.id
                     WHERE c.id <> ALL (s.path)
                )
                SELECT r.id
                  FROM record r
                  JOIN (SELECT root_id, MAX(marking) AS expected FROM subtree GROUP BY root_id) e ON e.root_id = r.id
                 WHERE r.rollup_marking <> e.expected
                 ORDER BY r.id
                """, String.class);
    }

    /** Recompute one record from its children and keep walking up while the value changes. */
    private void recomputeUpward(String startId) {
        String id = startId;
        boolean first = true;
        while (id != null) {
            // Lock first, then read the children in a new statement (a fresh snapshot).
            List<String[]> row = jdbc.query("SELECT parent_id FROM record WHERE id = ? FOR UPDATE",
                    (rs, n) -> new String[] {rs.getString(1)}, id);
            if (row.isEmpty()) {
                return;
            }
            int changed = jdbc.update("""
                    UPDATE record r
                       SET rollup_marking = GREATEST(r.marking,
                               COALESCE((SELECT MAX(c.rollup_marking) FROM record c WHERE c.parent_id = r.id), 1))
                     WHERE r.id = ?
                       AND r.rollup_marking IS DISTINCT FROM GREATEST(r.marking,
                               COALESCE((SELECT MAX(c.rollup_marking) FROM record c WHERE c.parent_id = r.id), 1))
                    """, id);
            // The written record's own row changed even if its rollup did not, so always visit its parent.
            if (changed == 0 && !first) {
                return;
            }
            first = false;
            id = row.get(0)[0];
        }
    }

    /**
     * A row lock cannot be taken on a record that does not exist yet, so writers that create
     * the same record, or a record and its parent, at the same moment would not see each other.
     * These locks are on the ids themselves, as a MarkLogic URI lock is. Later statements of
     * the transaction then see what the other writer committed.
     */
    private void lockIds(String... ids) {
        java.util.Arrays.stream(ids).filter(Objects::nonNull).distinct().sorted().forEach(id ->
                jdbc.query("SELECT pg_advisory_xact_lock(?, hashtext(?))", rs -> { }, ID_LOCK_SPACE, id));
    }

    private boolean hasChildren(String id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM record WHERE parent_id = ?)", Boolean.class, id));
    }

    private void assertNoCycle(String id, String parentId) {
        Boolean cycle = jdbc.queryForObject("""
                WITH RECURSIVE ancestors (id, parent_id, path) AS (
                    SELECT id, parent_id, ARRAY[id] FROM record WHERE id = ?
                    UNION ALL
                    SELECT r.id, r.parent_id, a.path || r.id
                      FROM ancestors a JOIN record r ON r.id = a.parent_id
                     WHERE r.id <> ALL (a.path)
                )
                SELECT EXISTS (SELECT 1 FROM ancestors WHERE id = ? OR parent_id = ?)
                """, Boolean.class, parentId, id, id);
        if (Boolean.TRUE.equals(cycle)) {
            throw new RollupException("ROLLUP-CYCLE", "Record " + id + " would be its own ancestor");
        }
    }

    /** Deadlocks between concurrent moves are retried, as MarkLogic retries a deadlocked update. */
    private <T> T withRetry(java.util.function.Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return work.get();
            } catch (ConcurrencyFailureException e) {
                if (attempt == MAX_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }
}
