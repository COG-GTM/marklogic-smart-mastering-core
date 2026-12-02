package org.example.synthetic.xdr;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Two separate PostgreSQL servers, one per domain. The service reaches domain B
 * only through LINK, so a test can take the link down and bring it back.
 */
@SpringBootTest
abstract class TwoDomainsTestBase {
    static final PostgreSQLContainer<?> DOMAIN_A = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("domain_a");
    static final PostgreSQLContainer<?> DOMAIN_B = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("domain_b");
    static final LinkProxy LINK;

    static {
        DOMAIN_A.start();
        DOMAIN_B.start();
        // Domain B owns its own schema; the relay only ever writes rows.
        Flyway.configure().dataSource(DOMAIN_B.getJdbcUrl(), DOMAIN_B.getUsername(), DOMAIN_B.getPassword())
                .locations("classpath:db/domain-b").load().migrate();
        try {
            LINK = new LinkProxy(DOMAIN_B.getHost(), DOMAIN_B.getMappedPort(5432));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void domains(DynamicPropertyRegistry registry) {
        registry.add("xdr.domain-a.url", DOMAIN_A::getJdbcUrl);
        registry.add("xdr.domain-a.username", DOMAIN_A::getUsername);
        registry.add("xdr.domain-a.password", DOMAIN_A::getPassword);
        registry.add("xdr.domain-b.url", () -> "jdbc:postgresql://127.0.0.1:" + LINK.port() + "/domain_b");
        registry.add("xdr.domain-b.username", DOMAIN_B::getUsername);
        registry.add("xdr.domain-b.password", DOMAIN_B::getPassword);
    }

    @Autowired
    RecordService records;
    @Autowired
    OutboxRelay relay;
    @Autowired
    @Qualifier("domainA")
    JdbcTemplate domainA;

    @Autowired
    @Qualifier("domainBDataSource")
    HikariDataSource linkPool;

    /** Reads domain B directly, not through the link, so checks work while the link is down. */
    static final JdbcTemplate DOMAIN_B_DIRECT = new JdbcTemplate(new org.springframework.jdbc.datasource
            .DriverManagerDataSource(DOMAIN_B.getJdbcUrl(), DOMAIN_B.getUsername(), DOMAIN_B.getPassword()));

    @BeforeEach
    void reset() throws IOException {
        LINK.up();
        // connections cut by an earlier test would otherwise fail the first delivery of this one
        linkPool.getHikariPoolMXBean().softEvictConnections();
        domainA.update("TRUNCATE record, outbox, release_audit");
        DOMAIN_B_DIRECT.update("TRUNCATE record, applied_change");
    }

    /** Runs the relay until nothing is pending; fails if that does not happen in time. */
    void drain() throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (domainA.queryForObject("SELECT count(*) FROM outbox WHERE status = 'PENDING'", Integer.class) > 0) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("outbox did not drain");
            }
            relay.runOnce();
            Thread.sleep(20);
        }
    }
}
