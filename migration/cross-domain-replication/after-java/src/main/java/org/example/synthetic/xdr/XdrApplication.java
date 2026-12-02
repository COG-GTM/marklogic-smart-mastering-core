package org.example.synthetic.xdr;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** SYNTHETIC EXAMPLE: cross-domain replication, "after" (Java on PostgreSQL) side. */
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
@EnableScheduling
public class XdrApplication {
    public static void main(String[] args) {
        SpringApplication.run(XdrApplication.class, args);
    }
}
