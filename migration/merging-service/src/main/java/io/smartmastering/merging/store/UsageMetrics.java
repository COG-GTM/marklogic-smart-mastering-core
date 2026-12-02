package io.smartmastering.merging.store;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Replaces telemetry.xqy (xdmp:feature-metric-increment / xdmp:feature-metric-status). */
@Repository
public class UsageMetrics {
  private final JdbcTemplate jdbc;

  public UsageMetrics(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * A sequence, because like the MarkLogic counter it is not transactional: concurrent merges neither
   * conflict on it nor need a second connection.
   */
  public void increment() {
    jdbc.queryForObject("SELECT nextval('usage_count_seq')", Long.class);
  }

  public long usageCount() {
    return jdbc.queryForObject("SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM usage_count_seq", Long.class);
  }
}
