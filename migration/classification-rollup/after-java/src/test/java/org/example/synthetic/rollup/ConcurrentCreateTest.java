package org.example.synthetic.rollup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Two writers that create records at the same moment cannot see each other's
 * uncommitted rows. Each case is raced many times.
 */
class ConcurrentCreateTest extends PostgresTestBase {
    private static final int ROUNDS = 150;

    @Autowired
    RecordService service;
    @Autowired
    JdbcTemplate jdbc;

    private ExecutorService pool;

    @BeforeEach
    void start() {
        jdbc.update("TRUNCATE record");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    @Test
    void parentAndHigherChildCreatedTogether() throws Exception {
        for (int i = 0; i < ROUNDS; i++) {
            String parent = "P-" + i;
            String child = "C-" + i;
            race(() -> service.put(parent, null, "Synthetic parent", "LEVEL-1"),
                    () -> service.put(child, parent, "Synthetic child", "LEVEL-4"));
            assertThat(service.find(parent).orElseThrow().rollupMarking()).as(parent).isEqualTo("LEVEL-4");
        }
        assertThat(service.violations()).isEmpty();
    }

    @Test
    void lateGrandparentCreatedWhileGrandchildIsRaised() throws Exception {
        for (int i = 0; i < ROUNDS; i++) {
            String grandparent = "G-" + i;
            String parent = "P-" + i;
            String child = "C-" + i;
            // the parent names a grandparent that does not exist yet
            service.put(parent, grandparent, "Synthetic parent", "LEVEL-1");
            service.put(child, parent, "Synthetic child", "LEVEL-1");
            race(() -> service.put(grandparent, null, "Synthetic grandparent", "LEVEL-1"),
                    () -> service.put(child, parent, "Synthetic child", "LEVEL-4"));
            assertThat(service.find(grandparent).orElseThrow().rollupMarking()).as(grandparent).isEqualTo("LEVEL-4");
        }
        assertThat(service.violations()).isEmpty();
    }

    @Test
    void sameChildCreatedUnderTwoParents() throws Exception {
        for (int i = 0; i < ROUNDS; i++) {
            String left = "L-" + i;
            String right = "R-" + i;
            String child = "C-" + i;
            service.put(left, null, "Synthetic parent", "LEVEL-1");
            service.put(right, null, "Synthetic parent", "LEVEL-1");
            race(() -> service.put(child, left, "Synthetic child", "LEVEL-4"),
                    () -> service.put(child, right, "Synthetic child", "LEVEL-3"));
            RecordView winner = service.find(child).orElseThrow();
            String loser = winner.parentId().equals(left) ? right : left;
            assertThat(service.find(winner.parentId()).orElseThrow().rollupMarking()).isEqualTo(winner.marking());
            assertThat(service.find(loser).orElseThrow().rollupMarking()).as(loser).isEqualTo("LEVEL-1");
        }
        assertThat(service.violations()).isEmpty();
    }

    @Test
    void twoNewRecordsNamingEachOtherAsParent() throws Exception {
        for (int i = 0; i < ROUNDS; i++) {
            String a = "A-" + i;
            String b = "B-" + i;
            List<Boolean> created = race(() -> service.put(a, b, "Synthetic record", "LEVEL-2"),
                    () -> service.put(b, a, "Synthetic record", "LEVEL-3"));
            assertThat(created).as("exactly one of %s and %s is accepted", a, b).containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM record x JOIN record y ON x.parent_id = y.id AND y.parent_id = x.id
                """, Integer.class)).isZero();
    }

    /** Runs both writes at once; true for a write that was accepted, false for one rejected as a cycle. */
    private List<Boolean> race(Runnable first, Runnable second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<Boolean> one = attempt(barrier, first);
        Callable<Boolean> two = attempt(barrier, second);
        Future<Boolean> a = pool.submit(one);
        Future<Boolean> b = pool.submit(two);
        return List.of(a.get(), b.get());
    }

    private static Callable<Boolean> attempt(CyclicBarrier barrier, Runnable write) {
        return () -> {
            barrier.await();
            try {
                write.run();
                return true;
            } catch (RollupException e) {
                assertThat(e.code()).isEqualTo("ROLLUP-CYCLE");
                return false;
            }
        };
    }
}
