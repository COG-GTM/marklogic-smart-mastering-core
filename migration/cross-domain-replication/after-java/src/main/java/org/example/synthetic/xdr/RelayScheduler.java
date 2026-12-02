package org.example.synthetic.xdr;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Replaces the scheduled Flexible Replication push task. Any number of instances may run. */
@Component
@ConditionalOnProperty(name = "xdr.relay.scheduled", matchIfMissing = true)
public class RelayScheduler {
    private static final Logger log = LoggerFactory.getLogger(RelayScheduler.class);

    private final OutboxRelay relay;
    private final int batchSize;

    public RelayScheduler(OutboxRelay relay, @Value("${xdr.relay.batch-size}") int batchSize) {
        this.relay = relay;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${xdr.relay.poll-interval-ms}")
    public void poll() {
        try {
            while (relay.runOnce() == batchSize) {
                // keep draining while full batches come back
            }
        } catch (RuntimeException e) {
            log.warn("relay pass failed, will run again: {}", e.toString());
        }
    }
}
