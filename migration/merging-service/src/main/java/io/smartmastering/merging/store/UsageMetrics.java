package io.smartmastering.merging.store;

import io.smartmastering.merging.xml.Ns;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Replaces telemetry.xqy (xdmp:feature-metric-increment / xdmp:feature-metric-status). */
@Repository
public class UsageMetrics {
  private final JdbcTemplate jdbc;

  public UsageMetrics(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void increment() {
    jdbc.update(
        "INSERT INTO usage_metrics (name, count) VALUES (?, 1) ON CONFLICT (name) DO UPDATE SET count = usage_metrics.count + 1",
        Ns.USAGE_COUNT);
  }

  public long usageCount() {
    List<Long> rows = jdbc.queryForList("SELECT count FROM usage_metrics WHERE name = ?", Long.class, Ns.USAGE_COUNT);
    return rows.isEmpty() ? 0L : rows.get(0);
  }
}
