package org.example.synthetic.xdr;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Two separate databases; there is deliberately no transaction that spans both. */
@Configuration
public class DomainConfig {
    @Bean(destroyMethod = "close")
    @Primary
    HikariDataSource domainADataSource(@Value("${xdr.domain-a.url}") String url,
            @Value("${xdr.domain-a.username}") String user, @Value("${xdr.domain-a.password}") String password) {
        HikariDataSource ds = new HikariDataSource(pool("domain-a", url, user, password));
        Flyway.configure().dataSource(ds).locations("classpath:db/domain-a").load().migrate();
        return ds;
    }

    /**
     * Audit rows are written on their own connections so that each is committed at once,
     * whatever happens to the relay's transaction afterwards.
     */
    @Bean(destroyMethod = "close")
    HikariDataSource domainAAuditDataSource(@Value("${xdr.domain-a.url}") String url,
            @Value("${xdr.domain-a.username}") String user, @Value("${xdr.domain-a.password}") String password) {
        HikariConfig config = pool("domain-a-audit", url, user, password);
        config.setMaximumPoolSize(4);
        return new HikariDataSource(config);
    }

    /** The schema of domain B is owned by domain B; see db/domain-b. The relay never migrates it. */
    @Bean(destroyMethod = "close")
    HikariDataSource domainBDataSource(@Value("${xdr.domain-b.url}") String url,
            @Value("${xdr.domain-b.username}") String user, @Value("${xdr.domain-b.password}") String password,
            @Value("${xdr.domain-b.connect-timeout-ms}") long connectTimeoutMs,
            @Value("${xdr.domain-b.socket-timeout-seconds}") int socketTimeoutSeconds) {
        HikariConfig config = pool("domain-b", url, user, password);
        config.setConnectionTimeout(connectTimeoutMs);
        // a domain B that accepts the connection and then stops answering is a failed delivery too
        config.addDataSourceProperty("socketTimeout", String.valueOf(socketTimeoutSeconds));
        config.setInitializationFailTimeout(-1); // start even when the link is down
        return new HikariDataSource(config);
    }

    private static HikariConfig pool(String name, String url, String user, String password) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        return config;
    }

    @Bean
    JdbcTemplate domainA(@Qualifier("domainADataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    JdbcTemplate domainAAudit(@Qualifier("domainAAuditDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    JdbcTemplate domainB(@Qualifier("domainBDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }

    @Bean
    TransactionTemplate domainATx(@Qualifier("domainADataSource") DataSource ds) {
        return new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @Bean
    TransactionTemplate domainBTx(@Qualifier("domainBDataSource") DataSource ds) {
        return new TransactionTemplate(new DataSourceTransactionManager(ds));
    }
}
