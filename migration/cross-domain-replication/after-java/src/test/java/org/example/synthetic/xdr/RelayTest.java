package org.example.synthetic.xdr;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.support.TransactionTemplate;

/** Edge cases that are specific to the outbox design, beyond the shared scenarios. */
class RelayTest extends TwoDomainsTestBase {
    @Autowired
    @Qualifier("domainATx")
    TransactionTemplate domainATx;

    @Autowired
    TargetGateway target;

    @Test
    void retriesWithGrowingDelayUntilTheLinkReturns() throws Exception {
        LINK.down();
        records.put("R-1", "Synthetic record R-1", "LEVEL-1", false, "Synthetic internal note");

        List<Long> delays = new ArrayList<>();
        for (int attempt = 1; attempt <= 4; attempt++) {
            awaitDue("R-1");
            assertThat(relay.runOnce()).isEqualTo(1);
            Map<String, Object> row = domainA.queryForMap(
                    "SELECT status, attempts, last_error, next_attempt_at FROM outbox WHERE record_id = 'R-1'");
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat(row.get("attempts")).isEqualTo(attempt);
            assertThat((String) row.get("last_error")).isNotBlank();
            delays.add(domainA.queryForObject("""
                    SELECT round(extract(epoch FROM next_attempt_at - last_attempt_at) * 1000)::bigint FROM outbox
                     WHERE record_id = 'R-1'
                    """, Long.class));
        }
        assertThat(delays).as("retry-min 50 ms doubling up to retry-max 400 ms").containsExactly(50L, 100L, 200L, 400L);
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        // a pass that runs before the retry is due does not attempt it
        domainA.update("UPDATE outbox SET next_attempt_at = now() + interval '1 hour'");
        assertThat(relay.runOnce()).isZero();
        domainA.update("UPDATE outbox SET next_attempt_at = now()");

        LINK.up();
        drain();
        assertThat(DOMAIN_B_DIRECT.queryForList("SELECT id, marking FROM record"))
                .containsExactly(Map.of("id", "R-1", "marking", "LEVEL-1"));
        Map<String, Object> done = domainA.queryForMap(
                "SELECT status, attempts, last_error FROM outbox WHERE record_id = 'R-1'");
        assertThat(done).containsEntry("status", "DONE").containsEntry("last_error", null);
        // 4 failures, then success; the first try after the outage can fail once more on a
        // pooled connection that the outage broke
        int attempts = (Integer) done.get("attempts");
        assertThat(attempts).isBetween(5, 6);
        // one audit entry per attempt, all for the same outbox row
        assertThat(domainA.queryForList("SELECT outcome FROM release_audit WHERE record_id = 'R-1'", String.class))
                .hasSize(attempts).containsOnly("RELEASED");
    }

    @Test
    void redeliveryAndOutOfOrderDeliveryAreHarmless() {
        target.upsert(10, "R-2", "Synthetic record R-2", "LEVEL-2");
        // the relay crashed after domain B committed and before domain A did: the same change comes again
        target.upsert(10, "R-2", "Synthetic record R-2", "LEVEL-2");
        assertThat(DOMAIN_B_DIRECT.queryForList("SELECT marking, source_seq FROM record WHERE id = 'R-2'"))
                .containsExactly(Map.of("marking", "LEVEL-2", "source_seq", 10L));
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM applied_change", Integer.class)).isEqualTo(1);

        // an older change arriving late must not overwrite or delete a newer copy
        target.upsert(7, "R-2", "Synthetic record R-2 (old)", "LEVEL-1");
        target.delete(8, "R-2");
        assertThat(DOMAIN_B_DIRECT.queryForMap("SELECT marking, source_seq FROM record WHERE id = 'R-2'"))
                .containsEntry("marking", "LEVEL-2").containsEntry("source_seq", 10L);

        target.delete(11, "R-2");
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        // nor may a change older than the recall bring the copy back
        target.upsert(9, "R-2", "Synthetic record R-2 (older than the recall)", "LEVEL-1");
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        target.upsert(12, "R-2", "Synthetic record R-2 (released again)", "LEVEL-1");
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT source_seq FROM record WHERE id = 'R-2'", Long.class))
                .isEqualTo(12L);

        // a recall that carries the same sequence number as the release it undoes still removes the copy
        target.delete(12, "R-2");
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        // and the other way round: a release that retries with the number of an interrupted recall
        target.upsert(12, "R-2", "Synthetic record R-2 (released again)", "LEVEL-1");
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isEqualTo(1);
        // still nothing older gets in
        target.delete(11, "R-2");
        target.upsert(11, "R-2", "Synthetic record R-2 (older)", "LEVEL-2");
        assertThat(DOMAIN_B_DIRECT.queryForMap("SELECT marking, source_seq FROM record WHERE id = 'R-2'"))
                .containsEntry("marking", "LEVEL-1").containsEntry("source_seq", 12L);
    }

    @Test
    void policyTightenedAfterAnInterruptedReleaseRecallsTheCopy() throws Exception {
        records.put("R-9", "Synthetic record R-9", "LEVEL-2", false, null);
        // the relay stops after domain B committed and before domain A did
        domainATx.executeWithoutResult(status -> {
            assertThat(relay.runOnce()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record WHERE id = 'R-9'", Integer.class))
                .isEqualTo(1);
        // the record does not change, so the retry carries the same sequence number as the release
        domainA.update("UPDATE release_policy SET ceiling = 'LEVEL-1' WHERE target = 'domain-b'");
        try {
            drain();
            assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
            assertThat(domainA.queryForList(
                    "SELECT outcome FROM release_audit WHERE record_id = 'R-9' ORDER BY id", String.class))
                    .containsExactly("RELEASED", "RECALLED");
        } finally {
            domainA.update("UPDATE release_policy SET ceiling = 'LEVEL-2' WHERE target = 'domain-b'");
        }
    }

    @Test
    void copyLeftByAnInterruptedReleaseIsRecalled() throws Exception {
        records.put("R-7", "Synthetic record R-7", "LEVEL-1", false, null);
        // the relay stops after domain B committed and before domain A did
        domainATx.executeWithoutResult(status -> {
            assertThat(relay.runOnce()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record WHERE id = 'R-7'", Integer.class))
                .isEqualTo(1);
        assertThat(domainA.queryForMap("SELECT status, attempts FROM outbox WHERE record_id = 'R-7'"))
                .containsEntry("status", "PENDING").containsEntry("attempts", 0);

        records.put("R-7", "Synthetic record R-7", "LEVEL-4", false, null);
        drain();
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        assertThat(domainA.queryForList(
                "SELECT outcome FROM release_audit WHERE record_id = 'R-7' ORDER BY id", String.class))
                .containsExactly("RELEASED", "RECALLED");
    }

    @Test
    void aRelayLeavesARecordWhoseOlderChangeAnotherRelayHolds() throws Exception {
        records.put("R-7", "Synthetic record R-7", "LEVEL-1", false, null);
        records.put("R-7", "Synthetic record R-7 (edited)", "LEVEL-1", false, null);
        domainATx.executeWithoutResult(status -> {
            // another relay instance is busy with the first change
            domainA.query("""
                    SELECT seq FROM outbox WHERE seq = (SELECT MIN(seq) FROM outbox WHERE record_id = 'R-7')
                       FOR UPDATE
                    """, rs -> { });
            try {
                assertThat(java.util.concurrent.CompletableFuture.supplyAsync(relay::runOnce)
                        .get(10, TimeUnit.SECONDS)).isZero();
            } catch (Exception e) {
                throw new AssertionError("the second relay did not leave the record alone", e);
            }
        });
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM record", Integer.class)).isZero();
        drain();
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT title FROM record WHERE id = 'R-7'", String.class))
                .isEqualTo("Synthetic record R-7 (edited)");
    }

    @Test
    void aRelayThatArrivesAfterAFailedAttemptWaitsForTheRetryTime() throws Exception {
        LINK.down();
        records.put("R-8", "Synthetic record R-8", "LEVEL-1", false, null);
        assertThat(relay.runOnce()).isEqualTo(1);
        // a second instance that had already picked R-8 as due reaches it only now
        domainA.update("UPDATE outbox SET next_attempt_at = now() + interval '1 hour' WHERE record_id = 'R-8'");
        domainATx.executeWithoutResult(status -> assertThat(relay.relay("R-8")).isFalse());
        assertThat(domainA.queryForObject("SELECT attempts FROM outbox WHERE record_id = 'R-8'", Integer.class))
                .isEqualTo(1);
        LINK.up();
    }

    @Test
    void domainBHasNoPlaceForInternalNotesOrHolds() {
        assertThat(DOMAIN_B_DIRECT.queryForList("""
                SELECT column_name FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = 'record' ORDER BY column_name
                """, String.class)).containsExactly("id", "marking", "source_seq", "title");
    }

    @Test
    void aTargetWithoutAPolicyReceivesNothing() throws Exception {
        domainA.update("UPDATE release_policy SET target = 'parked' WHERE target = 'domain-b'");
        try {
            records.put("R-3", "Synthetic record R-3", "LEVEL-1", false, null);
            drain();
            assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM applied_change", Integer.class)).isZero();
            assertThat(domainA.queryForMap("SELECT outcome, rule FROM release_audit WHERE record_id = 'R-3'"))
                    .containsEntry("outcome", "WITHHELD").containsEntry("rule", "no-policy");
        } finally {
            domainA.update("UPDATE release_policy SET target = 'domain-b' WHERE target = 'parked'");
        }
    }

    @Test
    void severalRelayInstancesDeliverEachChangeOnce() throws Exception {
        for (int i = 0; i < 120; i++) {
            records.put("M-" + i, "Synthetic record M-" + i, "LEVEL-" + (1 + i % 4), false, null);
        }
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> relays = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                relays.add(pool.submit(() -> {
                    start.await();
                    while (relay.runOnce() > 0) {
                        // keep going until nothing is due
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : relays) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        drain();
        // exactly one evaluation and at most one delivery per change, whichever instance took it
        assertThat(domainA.queryForObject("SELECT count(*) FROM release_audit", Integer.class)).isEqualTo(120);
        assertThat(domainA.queryForObject("SELECT count(DISTINCT record_id) FROM release_audit", Integer.class))
                .isEqualTo(120);
        assertThat(DOMAIN_B_DIRECT.queryForObject("SELECT count(*) FROM applied_change", Integer.class)).isEqualTo(60);
        assertThat(DOMAIN_B_DIRECT.queryForList("SELECT DISTINCT marking FROM record ORDER BY 1", String.class))
                .containsExactly("LEVEL-1", "LEVEL-2");
    }

    /**
     * Random writes from several threads while the link goes up and down and two relays run.
     * Whatever the interleaving: nothing above the ceiling or on hold is ever written to
     * domain B, and once everything has drained domain B holds exactly the releasable records.
     */
    @Test
    void neverCrossInvariantHoldsUnderConcurrentChangesAndLinkFlaps() throws Exception {
        int writers = 4;
        int recordsPerWriter = 10;
        ExecutorService pool = Executors.newFixedThreadPool(writers + 3);
        List<Future<?>> writing = new ArrayList<>();
        try {
            for (int w = 0; w < writers; w++) {
                int writer = w;
                writing.add(pool.submit(() -> {
                    Random random = new Random(1000 + writer);
                    for (int i = 0; i < 150; i++) {
                        String id = "N-" + writer + "-" + random.nextInt(recordsPerWriter);
                        int roll = random.nextInt(10);
                        if (roll == 0) {
                            records.delete(id);
                        } else {
                            // ids ending in 0 are always on hold: they must never cross
                            records.put(id, "Synthetic record " + id, "LEVEL-" + (1 + random.nextInt(4)),
                                    id.endsWith("-0") || roll == 1, "Synthetic internal note " + i);
                        }
                        Thread.sleep(2);
                    }
                    return null;
                }));
            }
            Future<?> flapping = pool.submit(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    LINK.down();
                    Thread.sleep(60);
                    LINK.up();
                    Thread.sleep(90);
                }
                return null;
            });
            List<Future<?>> relaying = new ArrayList<>();
            for (int r = 0; r < 2; r++) {
                relaying.add(pool.submit(() -> {
                    while (!Thread.currentThread().isInterrupted()) {
                        relay.runOnce();
                        Thread.sleep(5);
                    }
                    return null;
                }));
            }
            for (Future<?> f : writing) {
                f.get(120, TimeUnit.SECONDS);
            }
            // these loop until cancelled; one that is already done has thrown
            for (Future<?> f : relaying) {
                if (f.isDone()) {
                    f.get();
                }
            }
            if (flapping.isDone()) {
                flapping.get();
            }
            flapping.cancel(true);
            relaying.forEach(f -> f.cancel(true));
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        LINK.up();
        drain();

        assertThat(domainA.queryForObject("SELECT count(*) FROM outbox WHERE attempts > 1", Integer.class))
                .as("the link flaps really caused retries").isPositive();

        Map<String, String> expected = new HashMap<>();
        domainA.query("""
                SELECT id, marking FROM record WHERE NOT release_hold AND marking IN ('LEVEL-1', 'LEVEL-2')
                """, rs -> {
            expected.put(rs.getString(1), rs.getString(2));
        });
        Map<String, String> actual = new HashMap<>();
        DOMAIN_B_DIRECT.query("SELECT id, marking FROM record", rs -> {
            actual.put(rs.getString(1), rs.getString(2));
        });
        assertThat(actual).isEqualTo(expected);
        assertThat(expected).isNotEmpty();

        // every row ever written to domain B was for a releasable state: audited as RELEASED with LEVEL-1/2
        Set<Long> upserts = new TreeSet<>(DOMAIN_B_DIRECT.queryForList(
                "SELECT source_seq FROM applied_change WHERE op = 'UPSERT'", Long.class));
        Set<Long> releasedSeqs = new TreeSet<>(domainA.queryForList("""
                SELECT outbox_seq FROM release_audit
                 WHERE outcome = 'RELEASED' AND marking IN ('LEVEL-1', 'LEVEL-2')
                """, Long.class));
        assertThat(releasedSeqs).containsAll(upserts);
        assertThat(DOMAIN_B_DIRECT.queryForObject(
                "SELECT count(*) FROM applied_change WHERE record_id LIKE '%-0' AND op = 'UPSERT'", Integer.class))
                .as("records that were always on hold").isZero();
        assertThat(domainA.queryForObject(
                "SELECT count(*) FROM release_audit WHERE record_id LIKE '%-0' AND outcome = 'RELEASED'",
                Integer.class)).isZero();
    }

    private void awaitDue(String id) throws InterruptedException {
        while (!Boolean.TRUE.equals(domainA.queryForObject(
                "SELECT bool_and(next_attempt_at <= clock_timestamp()) FROM outbox WHERE record_id = ? AND status = 'PENDING'",
                Boolean.class, id))) {
            Thread.sleep(10);
        }
    }
}
