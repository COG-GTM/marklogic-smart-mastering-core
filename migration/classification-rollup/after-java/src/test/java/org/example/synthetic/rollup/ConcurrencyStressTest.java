package org.example.synthetic.rollup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Beyond the shared scenarios: random concurrent puts, moves and deletes over a
 * four-level tree, then a full recompute must agree with every stored rollup.
 */
class ConcurrencyStressTest extends PostgresTestBase {
    private static final int WRITERS = 12;
    private static final int OPS_PER_WRITER = 40;

    @Autowired
    RecordService service;
    @Autowired
    JdbcTemplate jdbc;

    @RepeatedTest(5)
    void randomConcurrentWritesLeaveEveryRollupCorrect() throws Exception {
        jdbc.update("TRUNCATE record");
        service.put("TOP", null, "Synthetic top", "LEVEL-1");
        for (int g = 0; g < 3; g++) {
            service.put("G" + g, "TOP", "Synthetic group", "LEVEL-1");
            for (int s = 0; s < 3; s++) {
                service.put("G" + g + "S" + s, "G" + g, "Synthetic subgroup", "LEVEL-1");
            }
        }

        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        try {
            List<Callable<Void>> writers = new ArrayList<>();
            for (int w = 0; w < WRITERS; w++) {
                Random random = new Random(w * 7919L + System.nanoTime());
                writers.add(() -> {
                    for (int i = 0; i < OPS_PER_WRITER; i++) {
                        String leaf = "LEAF-" + random.nextInt(30);
                        String subgroup = "G" + random.nextInt(3) + "S" + random.nextInt(3);
                        if (random.nextInt(4) == 0) {
                            service.delete(leaf);
                        } else {
                            // an existing leaf under another subgroup is moved by this put
                            service.put(leaf, subgroup, "Synthetic leaf", "LEVEL-" + (1 + random.nextInt(4)));
                        }
                    }
                    return null;
                });
            }
            for (Future<Void> done : pool.invokeAll(writers, 120, TimeUnit.SECONDS)) {
                done.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(service.violations()).isEmpty();
        Integer highestLeaf = jdbc.queryForObject(
                "SELECT COALESCE(MAX(marking), 1) FROM record WHERE id LIKE 'LEAF-%'", Integer.class);
        assertThat(service.find("TOP").orElseThrow().rollupMarking()).isEqualTo(Marking.ofRank(highestLeaf).label());
    }
}
